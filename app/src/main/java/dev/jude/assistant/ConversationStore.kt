package dev.jude.assistant

import android.content.Context
import android.content.SharedPreferences
import java.util.UUID
import dev.jude.contracts.Card


/** One stored action badge: what ran or what the user approved, plus its structured detail. */
data class StoredChip(
    val text: String,
    val ok: Boolean,
    val detail: ActionDetail? = null,
    /** Set when the badge opens an earlier conversation instead of expanding a detail. */
    val conversationId: String? = null,
)

/** One stored transcript entry. Chips are action badges kept inline with the text turns. */
data class StoredMessage(
    val fromUser: Boolean,
    val text: String,
    /** Attachment metadata at send time; the bytes are not persisted on the phone. */
    val attachment: AttachmentMeta? = null,
    val chip: StoredChip? = null,
    /** Usage OpenCode reported for this reply, when it was known. */
    val usage: TurnUsage? = null,
    /** Set while a queued send is waiting, failed, or was cancelled. */
    val delivery: MessageDelivery? = null,
    /** Why the queued send failed; only meaningful with [MessageDelivery.FAILED]. */
    val deliveryError: String? = null,
    /** Outbox request id, so the transcript row can be found after a restart. */
    val requestId: String? = null,
    /** Structured card shown above the reply; presentation only. */
    val card: Card? = null,
)

/** A conversation's metadata and its text transcript. */
data class Conversation(
    val id: String,
    val title: String,
    val updatedAt: Long,
    val messages: List<StoredMessage>,
    /** Accumulated usage reported by the backend; zero when no priced turn has run. */
    val costUsd: Double = 0.0,
    val inputTokens: Long = 0,
    val outputTokens: Long = 0,
    val cachedInputTokens: Long = 0,
)

/**
 * Local conversation history in SharedPreferences (file `jude_conversations`).
 *
 * One key per conversation (`conv_<id>`) plus `active_id`, so appending a turn parses and
 * serializes only that transcript, never every conversation. The active id is sent to the backend
 * as `conversationId`, so a conversation keeps its OpenCode session across launches and switches.
 *
 * Storage has no network dependency: every mutator returns the changed conversation (or null when
 * nothing changed) and the caller decides whether to sync it. Every write uses `apply()`.
 */
object ConversationStore {

    private const val PREFS = "jude_conversations"

    /** Legacy id from before per-conversation sessions; only used as an empty-store fallback. */
    const val INITIAL_ID = "main"

    private const val INITIAL_TITLE = ConversationCodec.INITIAL_TITLE
    private const val MAX_CONVERSATIONS = ConversationCodec.MAX_CONVERSATIONS
    private const val MAX_MESSAGES = ConversationCodec.MAX_MESSAGES

    private val lock = Any()

    /** The conversation the assistant currently talks to, created on first use. */
    fun active(context: Context): Conversation = synchronized(lock) {
        val state = read(context)
        state.conversations.firstOrNull { it.id == state.activeId }?.let { return it }
        state.conversations.firstOrNull()?.let { fallback ->
            writeActiveId(context, fallback.id)
            return fallback
        }
        val initial = newConversation()
        prefs(context).edit()
            .putString(ConversationCodec.conversationKey(initial.id), ConversationCodec.encode(initial))
            .putString(ConversationCodec.KEY_ACTIVE, initial.id)
            .apply()
        initial
    }

    fun activeId(context: Context): String = active(context).id

    /** Newest first. Never empty: the initial conversation is created when the store is empty. */
    fun list(context: Context): List<Conversation> {
        val conversations = synchronized(lock) { readConversations(storage(context)) }
        if (conversations.isEmpty()) return listOf(active(context))
        return conversations
    }

    /** Creates an empty conversation, makes it active, and drops the oldest non-active if over cap. */
    fun create(context: Context): Conversation = synchronized(lock) {
        val prefs = storage(context)
        val conversation = newConversation()
        val existing = readConversations(prefs)
        val dropped = evictedIds(existing)
        val editor = prefs.edit()
            .putString(
                ConversationCodec.conversationKey(conversation.id),
                ConversationCodec.encode(conversation),
            )
            .putString(ConversationCodec.KEY_ACTIVE, conversation.id)
        for (id in dropped) {
            editor.remove(ConversationCodec.conversationKey(id))
            ConversationMetaStore.clear(context, id)
            // A draft only means something inside a conversation that still exists.
            ConversationDrafts.clear(context, id)
        }
        editor.apply()
        conversation
    }

    fun select(context: Context, id: String) {
        synchronized(lock) {
            val prefs = storage(context)
            if (prefs.getString(ConversationCodec.KEY_ACTIVE, null) == id) return
            if (!prefs.contains(ConversationCodec.conversationKey(id))) return
            writeActiveId(context, id)
        }
    }

    /**
     * Creates a conversation with a caller-owned id when it does not exist yet, without making it
     * active. Briefings use this so every brief lands in its own stable history.
     */
    fun ensureConversation(context: Context, id: String, title: String): Conversation? {
        if (id.isBlank()) return null
        return synchronized(lock) {
            val prefs = storage(context)
            readConversation(prefs, id)?.let { return it }
            val conversation = Conversation(
                id = id,
                title = title.trim().ifBlank { INITIAL_TITLE },
                updatedAt = System.currentTimeMillis(),
                messages = emptyList(),
            )
            writeConversation(prefs, conversation)
            conversation
        }
    }

    /** Removes a conversation. The active one is never deleted. Returns true when it was removed. */
    fun delete(context: Context, id: String): Boolean = synchronized(lock) {
        val prefs = storage(context)
        if (prefs.getString(ConversationCodec.KEY_ACTIVE, null) == id) return false
        if (!prefs.contains(ConversationCodec.conversationKey(id))) return false
        val remaining = readConversations(prefs).filterNot { it.id == id }
        val editor = prefs.edit().remove(ConversationCodec.conversationKey(id))
        val active = activeIdOf(prefs, remaining)
        if (active == null) {
            editor.remove(ConversationCodec.KEY_ACTIVE)
        } else {
            editor.putString(ConversationCodec.KEY_ACTIVE, active)
        }
        editor.apply()
        ConversationMetaStore.clear(context, id)
        // The draft only means something inside a conversation that still exists.
        ConversationDrafts.clear(context, id)
        ConversationSync.delete(context, id)
        true
    }

    /**
     * Drops conversations the user opened and never touched: no messages, the placeholder title,
     * and no composer draft. A local rename or pin is intent too, so it keeps the thread as well.
     *
     * [keepId] is a conversation to protect whatever its state: the row the user just chose.
     * Opening the list passes null, so an untouched conversation the user is in is dropped too,
     * the way leaving a new thread drops it; the active id then falls back to the newest
     * conversation left. The store is never emptied, so a lone untouched thread survives.
     * Local removes are followed by a backend delete per id, the way [delete] does it.
     *
     * Returns true when at least one conversation was removed.
     */
    fun pruneEmpty(context: Context, keepId: String?): Boolean = synchronized(lock) {
        val prefs = storage(context)
        val conversations = readConversations(prefs)
        if (conversations.isEmpty()) return false
        val meta = ConversationMetaStore.meta(context)
        val removed = conversations.filter { conversation ->
            conversation.id != keepId &&
                conversation.id !in meta.pinned &&
                meta.titles[conversation.id] == null &&
                isUntouchedEmpty(conversation, ConversationDrafts.hasDraft(context, conversation.id))
        }.map { it.id }
        if (removed.isEmpty()) return false
        val remaining = conversations.filterNot { it.id in removed }
        // active() creates a conversation when the store is empty, so never remove the last one.
        if (remaining.isEmpty()) return false
        val editor = prefs.edit()
        for (id in removed) editor.remove(ConversationCodec.conversationKey(id))
        val active = activeIdOf(prefs, remaining)
        if (active == null) {
            editor.remove(ConversationCodec.KEY_ACTIVE)
        } else {
            editor.putString(ConversationCodec.KEY_ACTIVE, active)
        }
        editor.apply()
        for (id in removed) {
            ConversationMetaStore.clear(context, id)
            ConversationDrafts.clear(context, id)
            ConversationSync.delete(context, id)
        }
        true
    }

    /**
     * A thread opened and left before its first turn: no messages, the placeholder title, and no
     * composer draft. Pure so the pruning rule is unit tested without a context.
     */
    internal fun isUntouchedEmpty(conversation: Conversation, hasDraft: Boolean): Boolean =
        conversation.messages.isEmpty() &&
            conversation.title == INITIAL_TITLE &&
            !hasDraft

    /**
     * Ids that fall out of the conversation cap when one more is stored: the oldest by update
     * time, as many as the cap is exceeded. Pure so the eviction order is pinned by a unit test.
     */
    internal fun evictedIds(existing: List<Conversation>): List<String> {
        val excess = existing.size + 1 - MAX_CONVERSATIONS
        if (excess <= 0) return emptyList()
        return existing.sortedBy { it.updatedAt }.take(excess).map { it.id }
    }

    /** Appends a user turn and titles the conversation from its first user message. */
    fun appendUser(
        context: Context,
        conversationId: String,
        text: String,
        attachment: AttachmentMeta? = null,
        requestId: String? = null,
    ): Conversation? {
        val trimmed = text.trim()
        if (trimmed.isEmpty() && attachment == null) return null
        return synchronized(lock) {
            val prefs = storage(context)
            val conversation = readConversation(prefs, conversationId) ?: return null
            val firstUserMessage = conversation.messages.none { it.fromUser }
            val title = when {
                !firstUserMessage -> conversation.title
                trimmed.isNotEmpty() -> ConversationCodec.titleFor(trimmed)
                else -> ConversationCodec.titleFor(attachment?.name.orEmpty())
            }
            val updated = conversation.copy(
                title = title,
                updatedAt = System.currentTimeMillis(),
                messages = (conversation.messages + StoredMessage(
                    fromUser = true,
                    text = trimmed,
                    attachment = attachment,
                    requestId = requestId?.takeIf { it.isNotBlank() },
                )).takeLast(MAX_MESSAGES),
            )
            writeConversation(prefs, updated)
            updated
        }
    }

    /**
     * Stores the assistant text for a queued turn directly after its user turn. The outbox can
     * deliver several turns from one conversation in a single pass, and each answer belongs next
     * to the question it answered rather than at the end of the transcript.
     */
    fun insertAssistantAfter(
        context: Context,
        conversationId: String,
        requestId: String,
        text: String,
        usage: TurnUsage? = null,
    ): Conversation? {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || requestId.isBlank()) return null
        return synchronized(lock) {
            val prefs = storage(context)
            val conversation = readConversation(prefs, conversationId) ?: return null
            val messages = conversation.messages.toMutableList()
            val userIndex = messages.indexOfLast { it.fromUser && it.requestId == requestId }
            val reply = StoredMessage(false, trimmed, usage = usage)
            if (userIndex < 0) {
                messages.add(reply)
            } else {
                messages.add(userIndex + 1, reply)
            }
            val updated = conversation.copy(
                updatedAt = System.currentTimeMillis(),
                messages = messages.takeLast(MAX_MESSAGES),
            )
            writeConversation(prefs, updated)
            updated
        }
    }

    /**
     * Sets (or clears) the delivery state of the queued user turn with [requestId]. Returns the
     * changed conversation, or null when the turn is gone or nothing changed.
     */
    fun setMessageDelivery(
        context: Context,
        conversationId: String,
        requestId: String,
        delivery: MessageDelivery?,
        error: String? = null,
    ): Conversation? {
        if (requestId.isBlank()) return null
        return synchronized(lock) {
            val prefs = storage(context)
            val conversation = readConversation(prefs, conversationId) ?: return null
            val messages = conversation.messages.toMutableList()
            val index = messages.indexOfLast { it.fromUser && it.requestId == requestId }
            if (index < 0) return null
            val message = messages[index]
            val cleanError = error?.takeIf { it.isNotBlank() }
            if (message.delivery == delivery && message.deliveryError == cleanError) return null
            messages[index] = message.copy(delivery = delivery, deliveryError = cleanError)
            val updated = conversation.copy(
                updatedAt = System.currentTimeMillis(),
                messages = messages,
            )
            writeConversation(prefs, updated)
            updated
        }
    }

    /**
     * Stores the assistant text for a turn. Streaming bubbles call this only at the end of the
     * reply, so repeated calls replace the pending assistant message instead of appending.
     * Action chips are already stored as they happen, so they are kept after the reply text.
     */
    fun upsertAssistant(
        context: Context,
        conversationId: String,
        text: String,
        usage: TurnUsage? = null,
        card: Card? = null,
    ): Conversation? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        return synchronized(lock) {
            val prefs = storage(context)
            val conversation = readConversation(prefs, conversationId) ?: return null
            val trailingChips = conversation.messages.takeLastWhile { it.chip != null }
            val before = conversation.messages.dropLast(trailingChips.size)
            val last = before.lastOrNull()
            val reply = StoredMessage(false, trimmed, usage = usage, card = card)
            val messages = if (last != null && !last.fromUser && last.chip == null) {
                before.dropLast(1) + reply + trailingChips
            } else {
                before + reply + trailingChips
            }
            val updated = conversation.copy(
                updatedAt = System.currentTimeMillis(),
                messages = messages.takeLast(MAX_MESSAGES),
            )
            writeConversation(prefs, updated)
            updated
        }
    }

    /**
     * Replaces the text of the nth assistant turn counting from the end. Used by regenerate so the
     * existing bubble is rewritten in place instead of a second reply being appended.
     */
    fun replaceAssistant(
        context: Context,
        conversationId: String,
        ordinalFromEnd: Int,
        text: String,
        usage: TurnUsage? = null,
        card: Card? = null,
    ) {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || ordinalFromEnd <= 0) return
        synchronized(lock) {
            val prefs = storage(context)
            val conversation = readConversation(prefs, conversationId) ?: return
            val messages = conversation.messages.toMutableList()
            var remaining = ordinalFromEnd
            var target = -1
            for (position in messages.indices.reversed()) {
                val message = messages[position]
                if (message.fromUser || message.chip != null) continue
                remaining--
                if (remaining == 0) {
                    target = position
                    break
                }
            }
            if (target < 0) return
            messages[target] = messages[target].copy(text = trimmed, usage = usage, card = card)
            val updated = conversation.copy(
                updatedAt = System.currentTimeMillis(),
                messages = messages,
            )
            writeConversation(prefs, updated)
        }
    }

    /** Records the backend id on the newest user turn's attachment after a successful upload. */
    fun setAttachmentId(
        context: Context,
        conversationId: String,
        attachmentId: String,
    ): Conversation? {
        val id = attachmentId.trim()
        if (id.isEmpty()) return null
        return synchronized(lock) {
            val prefs = storage(context)
            val conversation = readConversation(prefs, conversationId) ?: return null
            val messages = conversation.messages.toMutableList()
            val messageIndex = messages.indexOfLast {
                it.fromUser && it.attachment != null && it.attachment.id == null
            }
            if (messageIndex < 0) return null
            val attachment = messages[messageIndex].attachment ?: return null
            messages[messageIndex] = messages[messageIndex].copy(
                attachment = attachment.copy(id = id),
            )
            val updated = conversation.copy(messages = messages)
            writeConversation(prefs, updated)
            updated
        }
    }

    /** Appends an action badge to the transcript, in the order the phone executed it. */
    fun appendChip(
        context: Context,
        conversationId: String,
        text: String,
        ok: Boolean,
        detail: ActionDetail? = null,
        linkConversationId: String? = null,
    ): Conversation? {
        val cleanText = text.trim()
        if (cleanText.isEmpty()) return null
        val cleanDetail = detail?.takeIf { !it.isEmpty() }
        val cleanLink = linkConversationId?.takeIf { it.isNotBlank() }
        return synchronized(lock) {
            val prefs = storage(context)
            val conversation = readConversation(prefs, conversationId) ?: return null
            val updated = conversation.copy(
                updatedAt = System.currentTimeMillis(),
                messages = (conversation.messages + StoredMessage(
                    fromUser = false,
                    text = "",
                    chip = StoredChip(cleanText, ok, cleanDetail, cleanLink),
                )).takeLast(MAX_MESSAGES),
            )
            writeConversation(prefs, updated)
            updated
        }
    }

    /**
     * Adds one turn's reported usage to the conversation total. No timestamp change and no push:
     * the backend keeps the authoritative total and the snapshot does not carry this field.
     */
    fun addUsage(context: Context, conversationId: String, usage: TurnUsage) {
        if (usage.isEmpty()) return
        synchronized(lock) {
            val prefs = storage(context)
            val conversation = readConversation(prefs, conversationId) ?: return
            val updated = conversation.copy(
                costUsd = conversation.costUsd + usage.costUsd,
                inputTokens = conversation.inputTokens + usage.inputTokens,
                outputTokens = conversation.outputTokens + usage.outputTokens,
                cachedInputTokens = conversation.cachedInputTokens + usage.cachedInputTokens,
            )
            writeConversation(prefs, updated)
        }
    }

    /** Replaces the local title with the one OpenCode assigned. */
    fun updateTitle(context: Context, conversationId: String, title: String): Conversation? {
        val clean = title.trim()
        if (clean.isEmpty()) return null
        return synchronized(lock) {
            val prefs = storage(context)
            val conversation = readConversation(prefs, conversationId) ?: return null
            if (conversation.title == clean) return null
            val updated = conversation.copy(title = clean)
            writeConversation(prefs, updated)
            updated
        }
    }

    /** Current snapshot for the sync client; null once the conversation is gone. */
    fun snapshot(context: Context, id: String): Conversation? = synchronized(lock) {
        readConversation(storage(context), id)
    }

    /** Parses the backend's `{ conversations: [...] }` response. */
    fun parseRemote(raw: String?): List<Conversation> = ConversationCodec.decodeRemote(raw)

    /**
     * Last-writer-wins merge of backend transcripts: a remote conversation replaces the local
     * one only when its `updatedAt` is newer. Conversations created offline are left untouched
     * because the backend has never seen them. Remote data is never pushed back.
     */
    fun mergeRemote(context: Context, remote: List<Conversation>): Boolean {
        val incoming = remote
            .filter { it.id.isNotBlank() && it.updatedAt > 0L }
            // A message-less placeholder with the initial title is an abandoned stub, not
            // history: a pull must not bring back one this phone has dropped.
            .filterNot { it.messages.isEmpty() && it.title == INITIAL_TITLE }
            .groupBy { it.id }
            .mapNotNull { (_, copies) -> copies.maxByOrNull { it.updatedAt } }
        if (incoming.isEmpty()) return false
        synchronized(lock) {
            val prefs = storage(context)
            val byId = readConversations(prefs).associateBy { it.id }.toMutableMap()
            val changedIds = mutableSetOf<String>()
            for (conversation in incoming) {
                val local = byId[conversation.id]
                if (local != null && conversation.updatedAt <= local.updatedAt) {
                    // The transcript is not newer, but the backend may know usage this phone does
                    // not: keep the larger aggregate without rewriting the message list.
                    val usage = local.copy(
                        costUsd = maxOf(local.costUsd, conversation.costUsd),
                        inputTokens = maxOf(local.inputTokens, conversation.inputTokens),
                        outputTokens = maxOf(local.outputTokens, conversation.outputTokens),
                        cachedInputTokens = maxOf(
                            local.cachedInputTokens,
                            conversation.cachedInputTokens,
                        ),
                    )
                    if (usage != local) {
                        byId[conversation.id] = usage
                        changedIds.add(conversation.id)
                    }
                    continue
                }
                byId[conversation.id] = conversation.copy(
                    messages = conversation.messages.takeLast(MAX_MESSAGES),
                )
                changedIds.add(conversation.id)
            }
            if (changedIds.isEmpty()) return false
            var merged = byId.values.sortedByDescending { it.updatedAt }
            val excess = merged.size - MAX_CONVERSATIONS
            val dropped = if (excess > 0) {
                // Keep the active thread even if it is one of the oldest, like create() does.
                val active = activeIdOf(prefs, merged)
                merged.filter { it.id != active }
                    .sortedBy { it.updatedAt }
                    .take(excess)
                    .map { it.id }
                    .toSet()
            } else {
                emptySet()
            }
            merged = merged.filterNot { it.id in dropped }
            val editor = prefs.edit()
            for (conversation in merged) {
                if (conversation.id !in changedIds) continue
                editor.putString(
                    ConversationCodec.conversationKey(conversation.id),
                    ConversationCodec.encode(conversation),
                )
            }
            for (id in dropped) editor.remove(ConversationCodec.conversationKey(id))
            editor.apply()
            return true
        }
    }

    // ------------------------------------------------------------- storage

    private data class State(val conversations: List<Conversation>, val activeId: String?)

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /**
     * Returns the preferences after the one-shot legacy split and the schema upgrade. The first
     * read rewrites the old single `conversations` array as one value per conversation, writes
     * `active_id`, removes the legacy key, and stamps the current schema version.
     */
    private fun storage(context: Context): SharedPreferences {
        val prefs = prefs(context)
        migrateLegacy(prefs)
        migrateSchema(prefs)
        return prefs
    }

    /**
     * Rewrites every stored transcript through the current codec once per schema bump. That makes
     * a shape change a normal read: old values are normalized on the way through, and the version
     * only advances after the whole set was written.
     */
    private fun migrateSchema(prefs: SharedPreferences) {
        if (LocalJson.version(prefs, PREFS) >= ConversationCodec.SCHEMA_VERSION) return
        val editor = prefs.edit()
        for ((key, value) in prefs.all) {
            if (!ConversationCodec.isConversationKey(key)) continue
            val conversation = ConversationCodec.decode(value as? String) ?: continue
            editor.putString(key, ConversationCodec.encode(conversation))
        }
        editor.putInt(LocalJson.versionKey(PREFS), ConversationCodec.SCHEMA_VERSION)
        editor.apply()
    }

    private fun migrateLegacy(prefs: SharedPreferences) {
        if (!prefs.contains(ConversationCodec.KEY_LEGACY)) return
        val plan = ConversationCodec.planLegacyMigration(
            prefs.all.mapValues { (_, value) -> value as? String },
        ) ?: return
        val editor = prefs.edit()
        for ((key, value) in plan.conversations) editor.putString(key, value)
        plan.activeId?.let { editor.putString(ConversationCodec.KEY_ACTIVE, it) }
        editor.remove(ConversationCodec.KEY_LEGACY)
        editor.apply()
    }

    private fun read(context: Context): State {
        val prefs = storage(context)
        val conversations = readConversations(prefs)
        return State(conversations, activeIdOf(prefs, conversations))
    }

    /** Every stored conversation, newest first. Parsing is only on this list path, never append. */
    private fun readConversations(prefs: SharedPreferences): List<Conversation> =
        prefs.all.entries
            .filter { ConversationCodec.isConversationKey(it.key) }
            .mapNotNull { (it.value as? String)?.let(ConversationCodec::decode) }
            .sortedByDescending { it.updatedAt }

    private fun readConversation(prefs: SharedPreferences, id: String): Conversation? =
        ConversationCodec.decode(prefs.getString(ConversationCodec.conversationKey(id), null))

    private fun activeIdOf(prefs: SharedPreferences, conversations: List<Conversation>): String? {
        val stored = prefs.getString(ConversationCodec.KEY_ACTIVE, null)
        if (stored != null && conversations.any { it.id == stored }) return stored
        return conversations.firstOrNull()?.id
    }

    private fun writeConversation(prefs: SharedPreferences, conversation: Conversation) {
        prefs.edit()
            .putString(
                ConversationCodec.conversationKey(conversation.id),
                ConversationCodec.encode(conversation),
            )
            .apply()
    }

    private fun writeActiveId(context: Context, id: String) {
        prefs(context).edit().putString(ConversationCodec.KEY_ACTIVE, id).apply()
    }

    /** Every conversation gets a new id, so the backend can never hand it an older session. */
    private fun newConversation(): Conversation = Conversation(
        id = "conv-" + UUID.randomUUID(),
        title = INITIAL_TITLE,
        updatedAt = System.currentTimeMillis(),
        messages = emptyList(),
    )
}
