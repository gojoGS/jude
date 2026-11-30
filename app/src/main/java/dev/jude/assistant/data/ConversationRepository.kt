package dev.jude.assistant.data

import android.content.Context
import androidx.room.withTransaction
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.jude.assistant.conversation.AttachmentMeta
import dev.jude.assistant.conversation.Conversation
import dev.jude.assistant.conversation.ConversationCodec
import dev.jude.assistant.conversation.ConversationDrafts
import dev.jude.assistant.conversation.ConversationSummary
import dev.jude.assistant.conversation.MessageDelivery
import dev.jude.assistant.conversation.StoredMessage
import dev.jude.assistant.conversation.TurnUsage
import dev.jude.assistant.data.db.AppStateEntity
import dev.jude.assistant.data.db.ConversationDao
import dev.jude.assistant.data.db.ConversationEntity
import dev.jude.assistant.data.db.ConversationSummaryRow
import dev.jude.assistant.data.db.ConversationWithMessages
import dev.jude.assistant.data.db.JudeDatabase
import dev.jude.assistant.data.db.MessageDao
import dev.jude.assistant.data.db.RowJson
import dev.jude.assistant.data.db.toEntity
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The conversation read/write surface the screens and the session use.
 *
 * It is suspend-first over Room: reads are Flows that re-emit after any table change, writes run
 * in a transaction and return the conversation as stored. Structured payloads stay JSON at the
 * boundary ([ActionDetailJson], [CardJson]) so the data layer does not leak the wire card type.
 */
interface ConversationRepository {

    /** Newest first. */
    fun observeAll(): Flow<List<Conversation>>

    /**
     * Newest first, metadata and counts only.
     *
     * The chats list uses this: it draws a title, a subtitle, and a timestamp, so it never needs a
     * transcript. [observeAll] stays for the callers that need the messages (sharing, merging,
     * title adoption).
     */
    fun observeSummaries(): Flow<List<ConversationSummary>>

    /** Null when the conversation does not exist. */
    fun observe(id: String): Flow<Conversation?>

    fun observeActive(): Flow<Conversation>

    suspend fun activeId(): String

    /** No-op when the id does not exist; returns the selected conversation or null. */
    suspend fun select(id: String): Conversation?

    /** Creates an empty conversation and makes it active. */
    suspend fun create(): Conversation

    /**
     * Creates a conversation with a caller-owned id, or returns the existing one and pins its
     * title. Briefings and automations use this so every run lands in its own stable history.
     * Returns null for a blank id.
     */
    suspend fun ensureConversation(id: String, title: String): Conversation?

    /** Removes a conversation. The active one is never deleted. True when it was removed. */
    suspend fun delete(id: String): Boolean

    suspend fun setPinned(id: String, pinned: Boolean)

    /** A blank title drops the override, so the synced title is used again. */
    suspend fun setTitleOverride(id: String, title: String?)

    /**
     * Appends a user turn. Invalid input (blank text and no attachment) leaves the conversation
     * unchanged and returns its current state. Throws [IllegalStateException] when [conversationId]
     * does not exist.
     */
    suspend fun appendUser(
        conversationId: String,
        text: String,
        attachment: AttachmentMeta?,
        requestId: String,
    ): Conversation

    /**
     * Appends an action chip. [detailJson] is the [ActionDetailJson] shape, [conversationIdLink]
     * makes the chip open an earlier conversation.
     */
    suspend fun appendChip(
        conversationId: String,
        text: String,
        ok: Boolean,
        detailJson: String?,
        conversationIdLink: String? = null,
    ): Conversation

    /** Replaces the trailing assistant turn (or appends one when the last turn is a user turn). */
    suspend fun upsertAssistant(
        conversationId: String,
        text: String,
        usage: TurnUsage?,
        cardJson: String?,
    ): Conversation

    /** Rewrites the nth assistant turn counting from the end, zero-based; null when nothing changed. */
    suspend fun replaceAssistant(
        conversationId: String,
        ordinalFromEnd: Int,
        text: String,
        usage: TurnUsage?,
        cardJson: String?,
    ): Conversation?

    /** Stores an answer for a queued turn directly after its question. */
    suspend fun insertAssistantAfter(
        conversationId: String,
        requestId: String,
        text: String,
        usage: TurnUsage?,
    ): Conversation?

    /** Sets or clears the delivery state of the user turn with [requestId]; null when absent. */
    suspend fun setDelivery(
        conversationId: String,
        requestId: String,
        delivery: MessageDelivery?,
        error: String?,
    ): Conversation?

    /** Adds one turn's usage to the conversation total. */
    suspend fun addUsage(conversationId: String, usage: TurnUsage)

    /** Records the uploaded attachment id on the newest not-yet-uploaded user turn. */
    suspend fun setAttachmentId(conversationId: String, attachmentId: String): Conversation?

    /** Replaces the local title with the one OpenCode assigned. */
    suspend fun updateTitle(conversationId: String, title: String): Conversation?

    /** Drops untouched empty conversations; returns how many were removed. */
    suspend fun pruneEmpty(keepId: String?): Int

    /** Hands the conversation to [ConversationSync], which debounces and coalesces the push. */
    suspend fun push(conversation: Conversation)

    suspend fun draft(conversationId: String): String

    suspend fun saveDraft(conversationId: String, text: String)
}

/**
 * [ConversationRepository] over Room.
 *
 * One repository-wide readiness gate waits for the one-shot preference import and the initial
 * conversation, so no Flow can emit an empty store and no write can race the import. Every
 * mutation runs in `withTransaction` and returns the stored aggregate.
 */
@Singleton
class RoomConversationRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: JudeDatabase,
    private val legacy: LegacyStoresImport,
    private val sync: ConversationPusher,
) : ConversationRepository {

    private val dao: ConversationDao = database.conversationDao()
    private val messages: MessageDao = database.messageDao()

    private val ready = CompletableDeferred<Unit>()
    private val readyLock = Mutex()

    // ---------------------------------------------------------------- reads

    override fun observeAll(): Flow<List<Conversation>> =
        dao.observeAll()
            .onStart { ensureReady() }
            .map { rows -> rows.map(ConversationWithMessages::toModel) }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)

    override fun observe(id: String): Flow<Conversation?> =
        dao.observe(id)
            .onStart { ensureReady() }
            .map { it?.toModel() }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)

    override fun observeSummaries(): Flow<List<ConversationSummary>> =
        dao.observeSummaries()
            .onStart { ensureReady() }
            .map { rows -> rows.map(ConversationSummaryRow::toSummary) }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)

    override fun observeActive(): Flow<Conversation> =
        dao.observeActive()
            .onStart { ensureReady() }
            .mapNotNull { it?.toModel() }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)

    override suspend fun activeId(): String {
        ensureReady()
        return dao.activeId() ?: error("No active conversation")
    }

    // ------------------------------------------------------------- selection

    override suspend fun select(id: String): Conversation? {
        ensureReady()
        return database.withTransaction {
            if (!dao.exists(id)) return@withTransaction null
            dao.setActive(id)
            loadModel(id)
        }
    }

    override suspend fun create(): Conversation {
        ensureReady()
        return database.withTransaction {
            val now = System.currentTimeMillis()
            val conversation = ConversationEntity(
                id = "conv-" + UUID.randomUUID(),
                title = ConversationPolicy.INITIAL_TITLE,
                updatedAt = now,
            )
            dao.insertConversation(conversation)
            dao.putAppState(AppStateEntity(activeConversationId = conversation.id))
            loadModel(conversation.id) ?: error("Created conversation is missing")
        }
    }

    override suspend fun ensureConversation(id: String, title: String): Conversation? {
        if (id.isBlank()) return null
        ensureReady()
        val clean = title.trim().ifBlank { ConversationPolicy.INITIAL_TITLE }
        return database.withTransaction {
            val existing = dao.load(id)
            if (existing != null) {
                if (existing.conversation.titleOverride == null) {
                    dao.setTitleOverride(id, clean)
                }
                loadModel(id)
            } else {
                dao.insertConversation(
                    ConversationEntity(
                        id = id,
                        title = clean,
                        updatedAt = System.currentTimeMillis(),
                        titleOverride = clean,
                    ),
                )
                loadModel(id)
            }
        }
    }

    override suspend fun delete(id: String): Boolean {
        ensureReady()
        val removed = database.withTransaction {
            if (id == dao.activeId()) return@withTransaction false
            if (!dao.exists(id)) return@withTransaction false
            dao.deleteConversation(id)
            true
        }
        if (removed) {
            withContext(Dispatchers.IO) { ConversationDrafts.clear(context, id) }
            sync.delete(id)
        }
        return removed
    }

    override suspend fun setPinned(id: String, pinned: Boolean) {
        ensureReady()
        dao.setPinned(id, pinned)
    }

    override suspend fun setTitleOverride(id: String, title: String?) {
        ensureReady()
        val clean = title?.trim()?.takeIf { it.isNotEmpty() }
        dao.setTitleOverride(id, clean)
    }

    // ---------------------------------------------------------------- writes

    override suspend fun appendUser(
        conversationId: String,
        text: String,
        attachment: AttachmentMeta?,
        requestId: String,
    ): Conversation {
        ensureReady()
        val trimmed = text.trim()
        if (trimmed.isEmpty() && attachment == null) return current(conversationId)
        return database.withTransaction {
            val row = dao.load(conversationId)
                ?: error("Conversation $conversationId does not exist")
            val now = stamp(row)
            val title = if (row.messages.none { it.fromUser }) {
                ConversationCodec.titleFor(
                    if (trimmed.isNotEmpty()) trimmed else attachment?.name.orEmpty(),
                )
            } else {
                row.conversation.title
            }
            dao.setTitle(conversationId, title, now)
            val message = StoredMessage(
                fromUser = true,
                text = trimmed,
                attachment = attachment,
                requestId = requestId.takeIf { it.isNotBlank() },
            )
            messages.insertMessage(
                message.toEntity(conversationId, messages.maxPosition(conversationId) + 1),
            )
            messages.trim(conversationId, ConversationPolicy.MAX_MESSAGES)
            loadModel(conversationId) ?: error("Conversation $conversationId disappeared")
        }
    }

    override suspend fun appendChip(
        conversationId: String,
        text: String,
        ok: Boolean,
        detailJson: String?,
        conversationIdLink: String?,
    ): Conversation {
        ensureReady()
        val cleanText = text.trim()
        if (cleanText.isEmpty()) return current(conversationId)
        val detail = ActionDetailJson.decode(detailJson)?.takeIf { !it.isEmpty() }
        val link = conversationIdLink?.takeIf { it.isNotBlank() }
        return database.withTransaction {
            val row = dao.load(conversationId)
                ?: error("Conversation $conversationId does not exist")
            val chip = dev.jude.assistant.conversation.StoredChip(cleanText, ok, detail, link)
            val message = StoredMessage(fromUser = false, text = "", chip = chip)
            messages.insertMessage(
                message.toEntity(conversationId, messages.maxPosition(conversationId) + 1),
            )
            dao.touch(conversationId, stamp(row))
            messages.trim(conversationId, ConversationPolicy.MAX_MESSAGES)
            loadModel(conversationId) ?: error("Conversation $conversationId disappeared")
        }
    }

    override suspend fun upsertAssistant(
        conversationId: String,
        text: String,
        usage: TurnUsage?,
        cardJson: String?,
    ): Conversation {
        ensureReady()
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return current(conversationId)
        val card = CardJson.decode(cardJson)
        return database.withTransaction {
            val row = dao.load(conversationId)
                ?: error("Conversation $conversationId does not exist")
            val rows = row.messages.sortedWith(compareBy({ it.position }, { it.rowId }))
            val trailingChips = rows.takeLastWhile { it.chipText != null }
            val before = rows.dropLast(trailingChips.size)
            val last = before.lastOrNull()
            if (last != null && !last.fromUser && last.chipText == null) {
                messages.updateMessage(
                    last.copy(
                        text = trimmed,
                        usagePresent = usage != null && !usage.isEmpty(),
                        usageCostUsd = usage?.costUsd ?: 0.0,
                        usageInputTokens = usage?.inputTokens ?: 0L,
                        usageOutputTokens = usage?.outputTokens ?: 0L,
                        usageCachedInputTokens = usage?.cachedInputTokens ?: 0L,
                        card = RowJson.encodeCard(card),
                    ),
                )
            } else {
                // The reply belongs before any chips that arrived while it streamed.
                val insertAt = (before.lastOrNull()?.position ?: -1L) + 1L
                messages.shiftFrom(conversationId, insertAt)
                val message = StoredMessage(false, trimmed, usage = usage, card = card)
                messages.insertMessage(message.toEntity(conversationId, insertAt))
            }
            dao.touch(conversationId, stamp(row))
            messages.trim(conversationId, ConversationPolicy.MAX_MESSAGES)
            loadModel(conversationId) ?: error("Conversation $conversationId disappeared")
        }
    }

    override suspend fun replaceAssistant(
        conversationId: String,
        ordinalFromEnd: Int,
        text: String,
        usage: TurnUsage?,
        cardJson: String?,
    ): Conversation? {
        ensureReady()
        val trimmed = text.trim()
        if (trimmed.isEmpty() || ordinalFromEnd < 0) return null
        return database.withTransaction {
            val row = dao.load(conversationId) ?: return@withTransaction null
            val target = row.messages
                .sortedWith(compareBy({ it.position }, { it.rowId }))
                .filter { !it.fromUser && it.chipText == null }
                .asReversed()
                .getOrNull(ordinalFromEnd)
                ?: return@withTransaction null
            messages.updateMessage(
                target.copy(
                    text = trimmed,
                    usagePresent = usage != null && !usage.isEmpty(),
                    usageCostUsd = usage?.costUsd ?: 0.0,
                    usageInputTokens = usage?.inputTokens ?: 0L,
                    usageOutputTokens = usage?.outputTokens ?: 0L,
                    usageCachedInputTokens = usage?.cachedInputTokens ?: 0L,
                    card = RowJson.encodeCard(CardJson.decode(cardJson)),
                ),
            )
            dao.touch(conversationId, stamp(row))
            loadModel(conversationId)
        }
    }

    override suspend fun insertAssistantAfter(
        conversationId: String,
        requestId: String,
        text: String,
        usage: TurnUsage?,
    ): Conversation? {
        ensureReady()
        val trimmed = text.trim()
        if (trimmed.isEmpty() || requestId.isBlank()) return null
        return database.withTransaction {
            val row = dao.load(conversationId) ?: return@withTransaction null
            val rows = row.messages.sortedWith(compareBy({ it.position }, { it.rowId }))
            val userIndex = rows.indexOfLast { it.fromUser && it.requestId == requestId }
            val insertAt = if (userIndex < 0) {
                (rows.lastOrNull()?.position ?: -1L) + 1L
            } else {
                rows[userIndex].position + 1L
            }
            if (userIndex >= 0) messages.shiftFrom(conversationId, insertAt)
            val message = StoredMessage(fromUser = false, text = trimmed, usage = usage)
            messages.insertMessage(message.toEntity(conversationId, insertAt))
            dao.touch(conversationId, stamp(row))
            messages.trim(conversationId, ConversationPolicy.MAX_MESSAGES)
            loadModel(conversationId)
        }
    }

    override suspend fun setDelivery(
        conversationId: String,
        requestId: String,
        delivery: MessageDelivery?,
        error: String?,
    ): Conversation? {
        ensureReady()
        if (requestId.isBlank()) return null
        val cleanError = error?.takeIf { it.isNotBlank() }
        return database.withTransaction {
            val row = dao.load(conversationId) ?: return@withTransaction null
            val message = row.messages.lastOrNull { it.fromUser && it.requestId == requestId }
                ?: return@withTransaction null
            if (message.delivery == delivery?.name && message.deliveryError == cleanError) {
                return@withTransaction null
            }
            messages.updateDelivery(conversationId, requestId, delivery?.name, cleanError)
            dao.touch(conversationId, stamp(row))
            loadModel(conversationId)
        }
    }

    override suspend fun addUsage(conversationId: String, usage: TurnUsage) {
        if (usage.isEmpty()) return
        ensureReady()
        dao.addUsage(
            id = conversationId,
            costUsd = usage.costUsd,
            inputTokens = usage.inputTokens,
            outputTokens = usage.outputTokens,
            cachedInputTokens = usage.cachedInputTokens,
        )
    }

    override suspend fun setAttachmentId(
        conversationId: String,
        attachmentId: String,
    ): Conversation? {
        ensureReady()
        val id = attachmentId.trim()
        if (id.isEmpty()) return null
        val updated = messages.setAttachmentId(conversationId, id)
        return if (updated == 0) null else loadModel(conversationId)
    }

    override suspend fun updateTitle(conversationId: String, title: String): Conversation? {
        ensureReady()
        val clean = title.trim()
        if (clean.isEmpty()) return null
        return database.withTransaction {
            val row = dao.load(conversationId) ?: return@withTransaction null
            if (row.conversation.title == clean) return@withTransaction null
            dao.updateConversation(row.conversation.copy(title = clean))
            loadModel(conversationId)
        }
    }

    override suspend fun pruneEmpty(keepId: String?): Int {
        ensureReady()
        val rows = dao.loadAll()
        if (rows.isEmpty()) return 0
        // Draft lookup outside the transaction: it reads another store and must not move the
        // transaction's dispatcher.
        val draftIds = withContext(Dispatchers.IO) {
            rows.map { it.conversation.id }
                .filter { ConversationDrafts.draft(context, it) != null }
                .toSet()
        }
        val removed = database.withTransaction {
            val current = dao.loadAll()
            val victims = current.filter { row ->
                ConversationPolicy.isUntouchedEmpty(
                    conversation = row.toModel(),
                    hasDraft = row.conversation.id in draftIds,
                ) && row.conversation.id != keepId
            }
            // The store is never emptied: the thread the user is in survives even if untouched.
            if (victims.size >= current.size) return@withTransaction emptyList<String>()
            victims.forEach { dao.deleteConversation(it.conversation.id) }
            val remaining = current.map { it.conversation.id }.toSet() -
                victims.map { it.conversation.id }.toSet()
            if (dao.activeId() !in remaining) {
                dao.setActive(dao.idsNewestFirst().firstOrNull())
            }
            victims.map { it.conversation.id }
        }
        removed.forEach { sync.delete(it) }
        return removed.size
    }

    override suspend fun push(conversation: Conversation) {
        sync.enqueue(conversation)
    }

    override suspend fun draft(conversationId: String): String =
        withContext(Dispatchers.IO) {
            ConversationDrafts.draft(context, conversationId).orEmpty()
        }

    override suspend fun saveDraft(conversationId: String, text: String) {
        withContext(Dispatchers.IO) { ConversationDrafts.save(context, conversationId, text) }
    }

    // ---------------------------------------------------------------- helpers

    private suspend fun ensureReady() {
        if (ready.isCompleted) return
        readyLock.withLock {
            if (ready.isCompleted) return
            legacy.ensureImported()
            database.withTransaction { ensureActiveRow() }
            ready.complete(Unit)
        }
    }

    /** Guarantees a conversation exists and the selection points at a live one. */
    private suspend fun ensureActiveRow() {
        if (dao.count() == 0) {
            val conversation = ConversationEntity(
                id = "conv-" + UUID.randomUUID(),
                title = ConversationPolicy.INITIAL_TITLE,
                updatedAt = System.currentTimeMillis(),
            )
            dao.insertConversation(conversation)
            dao.putAppState(AppStateEntity(activeConversationId = conversation.id))
            return
        }
        val active = dao.activeId()
        if (active == null || !dao.exists(active)) {
            dao.setActive(dao.idsNewestFirst().firstOrNull())
        }
    }

    private suspend fun loadModel(id: String): Conversation? = dao.load(id)?.toModel()

    private suspend fun current(conversationId: String): Conversation =
        loadModel(conversationId)
            ?: error("Conversation $conversationId does not exist")

    /** A write's timestamp, never earlier than the row it replaces. */
    private fun stamp(row: ConversationWithMessages): Long =
        maxOf(System.currentTimeMillis(), row.conversation.updatedAt)
}
