package dev.jude.assistant

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** One stored action badge: what ran or what the user approved, plus its structured detail. */
data class StoredChip(
    val text: String,
    val ok: Boolean,
    val detail: ActionDetail? = null,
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
 * The active conversation id is sent to the backend as `conversationId`, so a conversation keeps
 * its OpenCode session across launches and switches. The store is one small JSON array plus the
 * active id; no database or extra dependency is involved. Every write uses `apply()`.
 */
object ConversationStore {

    private const val PREFS = "jude_conversations"
    private const val KEY_CONVERSATIONS = "conversations"
    private const val KEY_ACTIVE = "active_id"

    /** Legacy id from before per-conversation sessions; only used as an empty-store fallback. */
    const val INITIAL_ID = "main"

    /** Every conversation gets a new id, so the backend can never hand it an older session. */
    private fun newId(): String = "conv-" + UUID.randomUUID()

    private const val INITIAL_TITLE = "New conversation"
    private const val MAX_CONVERSATIONS = 50
    private const val MAX_MESSAGES = 200
    private const val MAX_TITLE_CHARS = 52

    private val lock = Any()

    /** The conversation the assistant currently talks to, created on first use. */
    fun active(context: Context): Conversation {
        synchronized(lock) {
            val state = read(context)
            state.conversations.firstOrNull { it.id == state.activeId }?.let { return it }
            state.conversations.firstOrNull()?.let { fallback ->
                write(context, state.conversations, fallback.id)
                return fallback
            }
            val initial = Conversation(
                id = newId(),
                title = INITIAL_TITLE,
                updatedAt = System.currentTimeMillis(),
                messages = emptyList(),
            )
            write(context, listOf(initial), initial.id, initial.id)
            return initial
        }
    }

    fun activeId(context: Context): String = active(context).id

    /** Newest first. Never empty: the initial conversation is created when the store is empty. */
    fun list(context: Context): List<Conversation> {
        val conversations = synchronized(lock) { read(context).conversations }
        if (conversations.isEmpty()) return listOf(active(context))
        return conversations.sortedByDescending { it.updatedAt }
    }

    /** Creates an empty conversation, makes it active, and drops the oldest non-active if over cap. */
    fun create(context: Context): Conversation {
        synchronized(lock) {
            val state = read(context)
            val conversation = Conversation(
                id = newId(),
                title = INITIAL_TITLE,
                updatedAt = System.currentTimeMillis(),
                messages = emptyList(),
            )
            var conversations = state.conversations + conversation
            val excess = conversations.size - MAX_CONVERSATIONS
            if (excess > 0) {
                val drop = conversations
                    .filter { it.id != conversation.id }
                    .sortedBy { it.updatedAt }
                    .take(excess)
                    .map { it.id }
                    .toSet()
                conversations = conversations.filterNot { it.id in drop }
            }
            write(context, conversations, conversation.id, conversation.id)
            return conversation
        }
    }

    fun select(context: Context, id: String) {
        synchronized(lock) {
            val state = read(context)
            if (state.activeId == id) return
            if (state.conversations.none { it.id == id }) return
            write(context, state.conversations, id, id)
        }
    }

    /**
     * Creates a conversation with a caller-owned id when it does not exist yet, without making it
     * active. Briefings use this so every brief lands in its own stable history.
     */
    fun ensureConversation(context: Context, id: String, title: String): Conversation? {
        if (id.isBlank()) return null
        synchronized(lock) {
            val state = read(context)
            state.conversations.firstOrNull { it.id == id }?.let { return it }
            val conversation = Conversation(
                id = id,
                title = title.trim().ifBlank { INITIAL_TITLE },
                updatedAt = System.currentTimeMillis(),
                messages = emptyList(),
            )
            var conversations = state.conversations + conversation
            val excess = conversations.size - MAX_CONVERSATIONS
            if (excess > 0) {
                val drop = conversations
                    .filter { it.id != conversation.id && it.id != state.activeId }
                    .sortedBy { it.updatedAt }
                    .take(excess)
                    .map { it.id }
                    .toSet()
                conversations = conversations.filterNot { it.id in drop }
            }
            // No changed id: an empty conversation is not worth a push to the backend yet.
            write(context, conversations, state.activeId)
            return conversation
        }
    }

    /** Removes a conversation. The active one is never deleted. */
    fun delete(context: Context, id: String) {
        synchronized(lock) {
            val state = read(context)
            if (state.activeId == id) return
            val remaining = state.conversations.filterNot { it.id == id }
            if (remaining.size == state.conversations.size) return
            val activeId = if (remaining.any { it.id == state.activeId }) {
                state.activeId
            } else {
                remaining.firstOrNull()?.id ?: INITIAL_ID
            }
            write(context, remaining, activeId)
            ConversationMetaStore.clear(context, id)
            ConversationSync.delete(context, id)
        }
    }

    /** Appends a user turn and titles the conversation from its first user message. */
    fun appendUser(
        context: Context,
        conversationId: String,
        text: String,
        attachment: AttachmentMeta? = null,
    ) {
        val trimmed = text.trim()
        if (trimmed.isEmpty() && attachment == null) return
        synchronized(lock) {
            val state = read(context)
            val index = state.conversations.indexOfFirst { it.id == conversationId }
            if (index < 0) return
            val conversation = state.conversations[index]
            val firstUserMessage = conversation.messages.none { it.fromUser }
            val title = when {
                !firstUserMessage -> conversation.title
                trimmed.isNotEmpty() -> titleFor(trimmed)
                else -> titleFor(attachment?.name.orEmpty())
            }
            val updated = conversation.copy(
                title = title,
                updatedAt = System.currentTimeMillis(),
                messages = (conversation.messages + StoredMessage(true, trimmed, attachment))
                    .takeLast(MAX_MESSAGES),
            )
            write(
                context,
                state.conversations.toMutableList().also { it[index] = updated },
                state.activeId,
                conversationId,
            )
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
    ) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        synchronized(lock) {
            val state = read(context)
            val index = state.conversations.indexOfFirst { it.id == conversationId }
            if (index < 0) return
            val conversation = state.conversations[index]
            val trailingChips = conversation.messages.takeLastWhile { it.chip != null }
            val before = conversation.messages.dropLast(trailingChips.size)
            val last = before.lastOrNull()
            val reply = StoredMessage(false, trimmed, usage = usage)
            val messages = if (last != null && !last.fromUser && last.chip == null) {
                before.dropLast(1) + reply + trailingChips
            } else {
                before + reply + trailingChips
            }
            val updated = conversation.copy(
                updatedAt = System.currentTimeMillis(),
                messages = messages.takeLast(MAX_MESSAGES),
            )
            write(
                context,
                state.conversations.toMutableList().also { it[index] = updated },
                state.activeId,
                conversationId,
            )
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
    ) {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || ordinalFromEnd <= 0) return
        synchronized(lock) {
            val state = read(context)
            val index = state.conversations.indexOfFirst { it.id == conversationId }
            if (index < 0) return
            val conversation = state.conversations[index]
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
            messages[target] = messages[target].copy(text = trimmed, usage = usage)
            val updated = conversation.copy(
                updatedAt = System.currentTimeMillis(),
                messages = messages,
            )
            write(
                context,
                state.conversations.toMutableList().also { it[index] = updated },
                state.activeId,
                conversationId,
            )
        }
    }

    /** Records the backend id on the newest user turn's attachment after a successful upload. */
    fun setAttachmentId(context: Context, conversationId: String, attachmentId: String) {
        val id = attachmentId.trim()
        if (id.isEmpty()) return
        synchronized(lock) {
            val state = read(context)
            val index = state.conversations.indexOfFirst { it.id == conversationId }
            if (index < 0) return
            val conversation = state.conversations[index]
            val messages = conversation.messages.toMutableList()
            val messageIndex = messages.indexOfLast {
                it.fromUser && it.attachment != null && it.attachment.id == null
            }
            if (messageIndex < 0) return
            val attachment = messages[messageIndex].attachment ?: return
            messages[messageIndex] = messages[messageIndex].copy(
                attachment = attachment.copy(id = id),
            )
            val updated = conversation.copy(messages = messages)
            write(
                context,
                state.conversations.toMutableList().also { it[index] = updated },
                state.activeId,
                conversationId,
            )
        }
    }

    /** Appends an action badge to the transcript, in the order the phone executed it. */
    fun appendChip(
        context: Context,
        conversationId: String,
        text: String,
        ok: Boolean,
        detail: ActionDetail? = null,
    ) {
        val cleanText = text.trim()
        if (cleanText.isEmpty()) return
        val cleanDetail = detail?.takeIf { !it.isEmpty() }
        synchronized(lock) {
            val state = read(context)
            val index = state.conversations.indexOfFirst { it.id == conversationId }
            if (index < 0) return
            val conversation = state.conversations[index]
            val updated = conversation.copy(
                updatedAt = System.currentTimeMillis(),
                messages = (conversation.messages + StoredMessage(
                    fromUser = false,
                    text = "",
                    chip = StoredChip(cleanText, ok, cleanDetail),
                )).takeLast(MAX_MESSAGES),
            )
            write(
                context,
                state.conversations.toMutableList().also { it[index] = updated },
                state.activeId,
                conversationId,
            )
        }
    }

    /**
     * Adds one turn's reported usage to the conversation total. No timestamp change and no push:
     * the backend keeps the authoritative total and the snapshot does not carry this field.
     */
    fun addUsage(context: Context, conversationId: String, usage: TurnUsage) {
        if (usage.isEmpty()) return
        synchronized(lock) {
            val state = read(context)
            val index = state.conversations.indexOfFirst { it.id == conversationId }
            if (index < 0) return
            val conversation = state.conversations[index]
            val updated = conversation.copy(
                costUsd = conversation.costUsd + usage.costUsd,
                inputTokens = conversation.inputTokens + usage.inputTokens,
                outputTokens = conversation.outputTokens + usage.outputTokens,
                cachedInputTokens = conversation.cachedInputTokens + usage.cachedInputTokens,
            )
            write(
                context,
                state.conversations.toMutableList().also { it[index] = updated },
                state.activeId,
            )
        }
    }

    /** Replaces the local title with the one OpenCode assigned. Returns true when it changed. */
    fun updateTitle(context: Context, conversationId: String, title: String): Boolean {
        val clean = title.trim()
        if (clean.isEmpty()) return false
        synchronized(lock) {
            val state = read(context)
            val index = state.conversations.indexOfFirst { it.id == conversationId }
            if (index < 0) return false
            val conversation = state.conversations[index]
            if (conversation.title == clean) return false
            val updated = conversation.copy(title = clean)
            write(
                context,
                state.conversations.toMutableList().also { it[index] = updated },
                state.activeId,
                conversationId,
            )
            return true
        }
    }

    // ------------------------------------------------------------------ json

    private data class State(val conversations: List<Conversation>, val activeId: String)

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun read(context: Context): State {
        val prefs = prefs(context)
        val conversations = parseConversations(prefs.getString(KEY_CONVERSATIONS, null))
        val storedActive = prefs.getString(KEY_ACTIVE, null)
        val activeId = when {
            storedActive != null && conversations.any { it.id == storedActive } -> storedActive
            conversations.isNotEmpty() -> conversations.first().id
            else -> INITIAL_ID
        }
        return State(conversations, activeId)
    }

    /**
     * Writes the store and, when `changedId` is set, schedules a background push of that
     * conversation. Remote merges pass no id, so a pull never echoes back to the backend.
     */
    private fun write(
        context: Context,
        conversations: List<Conversation>,
        activeId: String,
        changedId: String? = null,
    ) {
        val array = JSONArray()
        for (conversation in conversations) array.put(toJson(conversation))
        prefs(context).edit()
            .putString(KEY_CONVERSATIONS, array.toString())
            .putString(KEY_ACTIVE, activeId)
            .apply()
        if (changedId != null) {
            conversations.firstOrNull { it.id == changedId }?.let { changed ->
                ConversationSync.push(context, changed)
            }
        }
    }

    /** The exact object shape stored locally and sent to PUT /conversations/:id. */
    internal fun toJson(conversation: Conversation): JSONObject {
        val messages = JSONArray()
        for (message in conversation.messages) {
            messages.put(
                JSONObject()
                    .put("fromUser", message.fromUser)
                    .put("text", message.text)
                    .apply {
                        message.attachment?.let { attachment ->
                            put("attachment", attachment.name)
                            attachment.mime?.takeIf { it.isNotBlank() }?.let {
                                put("attachmentMime", it)
                            }
                            if (attachment.size > 0L) put("attachmentSize", attachment.size)
                            attachment.id?.takeIf { it.isNotBlank() }?.let {
                                put("attachmentId", it)
                            }
                        }
                        message.chip?.let { chip ->
                            put(
                                "chip",
                                JSONObject()
                                    .put("text", chip.text)
                                    .put("ok", chip.ok)
                                    .apply { putDetail(chip.detail) },
                            )
                        }
                        message.usage?.takeUnless { it.isEmpty() }?.let { usage ->
                            put("usage", usage.toJson())
                        }
                    },
            )
        }
        return JSONObject()
            .put("id", conversation.id)
            .put("title", conversation.title)
            .put("updatedAt", conversation.updatedAt)
            .put("messages", messages)
            .apply {
                if (conversation.costUsd > 0.0) put("costUsd", conversation.costUsd)
                if (conversation.inputTokens > 0) put("inputTokens", conversation.inputTokens)
                if (conversation.outputTokens > 0) put("outputTokens", conversation.outputTokens)
                if (conversation.cachedInputTokens > 0) {
                    put("cachedInputTokens", conversation.cachedInputTokens)
                }
            }
    }

    private fun TurnUsage.toJson(): JSONObject = JSONObject()
        .put("costUsd", costUsd)
        .put("inputTokens", inputTokens)
        .put("outputTokens", outputTokens)
        .put("cachedInputTokens", cachedInputTokens)

    private fun JSONObject.putDetail(detail: ActionDetail?) {
        if (detail == null) return
        if (detail.kind.isNotBlank()) put("kind", detail.kind)
        if (detail.summary.isNotBlank()) put("summary", detail.summary)
        if (detail.fields.isNotEmpty()) {
            put(
                "fields",
                JSONArray(
                    detail.fields.map {
                        JSONObject().put("label", it.label).put("value", it.value)
                    },
                ),
            )
        }
        if (detail.note.isNotBlank()) put("note", detail.note)
    }

    /** Current snapshot for the sync client; null once the conversation is gone. */
    fun snapshot(context: Context, id: String): Conversation? = synchronized(lock) {
        read(context).conversations.firstOrNull { it.id == id }
    }

    /**
     * Parses the backend's `{ conversations: [...] }` response. Session-only entries without a
     * usable timestamp are skipped, and malformed JSON yields an empty list.
     */
    fun parseRemote(raw: String?): List<Conversation> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONObject(raw).optJSONArray("conversations") ?: return emptyList()
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val conversation = parseConversation(item) ?: continue
                    if (conversation.updatedAt <= 0L) continue
                    add(conversation)
                }
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    /**
     * Last-writer-wins merge of backend transcripts: a remote conversation replaces the local
     * one only when its `updatedAt` is newer. Conversations created offline are left untouched
     * because the backend has never seen them.
     */
    fun mergeRemote(context: Context, remote: List<Conversation>): Boolean {
        val incoming = remote
            .filter { it.id.isNotBlank() && it.updatedAt > 0L }
            .groupBy { it.id }
            .mapNotNull { (_, copies) -> copies.maxByOrNull { it.updatedAt } }
        if (incoming.isEmpty()) return false
        synchronized(lock) {
            val state = read(context)
            val byId = state.conversations.associateBy { it.id }.toMutableMap()
            var changed = false
            for (conversation in incoming) {
                val local = byId[conversation.id]
                if (local != null && conversation.updatedAt <= local.updatedAt) {
                    // The transcript is not newer, but the backend may know usage this phone
                    // missed. Both sides only accumulate, so keeping the larger total is safe.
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
                        changed = true
                    }
                    continue
                }
                byId[conversation.id] = conversation.copy(
                    messages = conversation.messages.takeLast(MAX_MESSAGES),
                )
                changed = true
            }
            if (!changed) return false
            var merged = byId.values.sortedByDescending { it.updatedAt }
            val excess = merged.size - MAX_CONVERSATIONS
            if (excess > 0) {
                // Keep the active thread even if it is one of the oldest, like create() does.
                val drop = merged
                    .filter { it.id != state.activeId }
                    .sortedBy { it.updatedAt }
                    .take(excess)
                    .map { it.id }
                    .toSet()
                merged = merged.filterNot { it.id in drop }
            }
            ConversationSync.suppress {
                write(context, merged, state.activeId)
            }
            return true
        }
    }

    /** Malformed JSON is treated as an empty store, never a crash. */
    private fun parseConversations(raw: String?): List<Conversation> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    parseConversation(item)?.let { add(it) }
                }
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun parseConversation(item: JSONObject): Conversation? {
        val id = item.optString("id").takeIf { it.isNotBlank() } ?: return null
        return Conversation(
            id = id,
            title = item.optString("title").ifBlank { INITIAL_TITLE },
            updatedAt = item.optLong("updatedAt", 0L),
            messages = parseMessages(item.optJSONArray("messages")).takeLast(MAX_MESSAGES),
            costUsd = item.optDouble("costUsd", 0.0).takeIf { it.isFinite() && it > 0.0 } ?: 0.0,
            inputTokens = item.optLong("inputTokens", 0L).coerceAtLeast(0L),
            outputTokens = item.optLong("outputTokens", 0L).coerceAtLeast(0L),
            cachedInputTokens = item.optLong("cachedInputTokens", 0L).coerceAtLeast(0L),
        )
    }

    private fun parseMessages(array: JSONArray?): List<StoredMessage> {
        if (array == null) return emptyList()
        return try {
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val text = item.optString("text")
                    val attachment = item.optString("attachment")
                        .takeIf { it.isNotBlank() }
                        ?.let { name ->
                            AttachmentMeta(
                                name = name,
                                mime = item.optString("attachmentMime")
                                    .takeIf { it.isNotBlank() },
                                size = item.optLong("attachmentSize", 0L),
                                id = item.optString("attachmentId")
                                    .takeIf { it.isNotBlank() },
                            )
                        }
                    val chip = parseChip(item.optJSONObject("chip"))
                    val usage = parseUsage(item.optJSONObject("usage"))
                    if (chip == null && text.isEmpty() && attachment == null) continue
                    add(StoredMessage(item.optBoolean("fromUser", false), text, attachment, chip, usage))
                }
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun parseUsage(item: JSONObject?): TurnUsage? {
        if (item == null) return null
        val usage = TurnUsage(
            costUsd = item.optDouble("costUsd", 0.0).takeIf { it.isFinite() && it > 0.0 } ?: 0.0,
            inputTokens = item.optLong("inputTokens", 0L).coerceAtLeast(0L),
            outputTokens = item.optLong("outputTokens", 0L).coerceAtLeast(0L),
            cachedInputTokens = item.optLong("cachedInputTokens", 0L).coerceAtLeast(0L),
        )
        return usage.takeUnless { it.isEmpty() }
    }

    private fun parseChip(item: JSONObject?): StoredChip? {
        if (item == null) return null
        val text = item.optString("text").trim()
        if (text.isEmpty()) return null
        return StoredChip(text, item.optBoolean("ok", false), parseDetail(item))
    }

    /**
     * Reads the structured detail, falling back to the `detail` paragraph older transcripts used,
     * so existing conversations stay expandable after the upgrade.
     */
    private fun parseDetail(item: JSONObject): ActionDetail? {
        val kind = item.optString("kind").trim()
        val summary = item.optString("summary").trim()
        val note = item.optString("note").trim()
        val fields = buildList {
            val raw = item.optJSONArray("fields") ?: return@buildList
            for (index in 0 until raw.length()) {
                val field = raw.optJSONObject(index) ?: continue
                val label = field.optString("label").trim()
                val value = field.optString("value").trim()
                if (label.isNotEmpty() && value.isNotEmpty()) add(DetailFact(label, value))
            }
        }
        if (kind.isEmpty() && summary.isEmpty() && fields.isEmpty() && note.isEmpty()) {
            val legacy = item.optString("detail").trim()
            return legacy.takeIf { it.isNotEmpty() }?.let { ActionDetail(summary = it) }
        }
        return ActionDetail(kind, summary, fields, note).takeIf { !it.isEmpty() }
    }

    // ----------------------------------------------------------------- title

    private fun titleFor(text: String): String {
        val collapsed = text.replace(Regex("\\s+"), " ").trim()
        if (collapsed.isEmpty()) return INITIAL_TITLE
        if (collapsed.length <= MAX_TITLE_CHARS) return collapsed
        return collapsed.take(MAX_TITLE_CHARS).trimEnd() + "…"
    }
}
