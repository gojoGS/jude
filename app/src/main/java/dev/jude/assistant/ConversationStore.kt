package dev.jude.assistant

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** One stored transcript entry. Action chips are UI affordances and are never stored. */
data class StoredMessage(
    val fromUser: Boolean,
    val text: String,
    /** File name at send time; the attachment bytes are not persisted on the phone. */
    val attachment: String? = null,
)

/** A conversation's metadata and its text transcript. */
data class Conversation(
    val id: String,
    val title: String,
    val updatedAt: Long,
    val messages: List<StoredMessage>,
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

    /** The pre-existing conversation id, kept so the current backend session survives the update. */
    const val INITIAL_ID = "main"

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
                id = INITIAL_ID,
                title = INITIAL_TITLE,
                updatedAt = System.currentTimeMillis(),
                messages = emptyList(),
            )
            write(context, listOf(initial), initial.id)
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
                id = "conv-" + UUID.randomUUID(),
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
            write(context, conversations, conversation.id)
            return conversation
        }
    }

    fun select(context: Context, id: String) {
        synchronized(lock) {
            val state = read(context)
            if (state.activeId == id) return
            if (state.conversations.none { it.id == id }) return
            write(context, state.conversations, id)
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
        }
    }

    /** Appends a user turn and titles the conversation from its first user message. */
    fun appendUser(
        context: Context,
        conversationId: String,
        text: String,
        attachment: String? = null,
    ) {
        val trimmed = text.trim()
        if (trimmed.isEmpty() && attachment.isNullOrBlank()) return
        synchronized(lock) {
            val state = read(context)
            val index = state.conversations.indexOfFirst { it.id == conversationId }
            if (index < 0) return
            val conversation = state.conversations[index]
            val firstUserMessage = conversation.messages.none { it.fromUser }
            val title = when {
                !firstUserMessage -> conversation.title
                trimmed.isNotEmpty() -> titleFor(trimmed)
                else -> titleFor(attachment.orEmpty())
            }
            val updated = conversation.copy(
                title = title,
                updatedAt = System.currentTimeMillis(),
                messages = (conversation.messages + StoredMessage(true, trimmed, attachment))
                    .takeLast(MAX_MESSAGES),
            )
            write(context, state.conversations.toMutableList().also { it[index] = updated }, state.activeId)
        }
    }

    /**
     * Stores the assistant text for a turn. Streaming bubbles call this only at the end of the
     * reply, so repeated calls replace the pending assistant message instead of appending.
     */
    fun upsertAssistant(context: Context, conversationId: String, text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        synchronized(lock) {
            val state = read(context)
            val index = state.conversations.indexOfFirst { it.id == conversationId }
            if (index < 0) return
            val conversation = state.conversations[index]
            val last = conversation.messages.lastOrNull()
            val messages = if (last != null && !last.fromUser) {
                conversation.messages.dropLast(1) + StoredMessage(false, trimmed)
            } else {
                conversation.messages + StoredMessage(false, trimmed)
            }
            val updated = conversation.copy(
                updatedAt = System.currentTimeMillis(),
                messages = messages.takeLast(MAX_MESSAGES),
            )
            write(context, state.conversations.toMutableList().also { it[index] = updated }, state.activeId)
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
            write(context, state.conversations.toMutableList().also { it[index] = updated }, state.activeId)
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

    private fun write(context: Context, conversations: List<Conversation>, activeId: String) {
        val array = JSONArray()
        for (conversation in conversations) {
            val messages = JSONArray()
            for (message in conversation.messages) {
                messages.put(
                    JSONObject()
                        .put("fromUser", message.fromUser)
                        .put("text", message.text)
                        .apply {
                            if (message.attachment != null) put("attachment", message.attachment)
                        },
                )
            }
            array.put(
                JSONObject()
                    .put("id", conversation.id)
                    .put("title", conversation.title)
                    .put("updatedAt", conversation.updatedAt)
                    .put("messages", messages),
            )
        }
        prefs(context).edit()
            .putString(KEY_CONVERSATIONS, array.toString())
            .putString(KEY_ACTIVE, activeId)
            .apply()
    }

    /** Malformed JSON is treated as an empty store, never a crash. */
    private fun parseConversations(raw: String?): List<Conversation> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val id = item.optString("id").takeIf { it.isNotBlank() } ?: continue
                    add(
                        Conversation(
                            id = id,
                            title = item.optString("title").ifBlank { INITIAL_TITLE },
                            updatedAt = item.optLong("updatedAt", 0L),
                            messages = parseMessages(item.optJSONArray("messages"))
                                .takeLast(MAX_MESSAGES),
                        ),
                    )
                }
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun parseMessages(array: JSONArray?): List<StoredMessage> {
        if (array == null) return emptyList()
        return try {
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val text = item.optString("text")
                    val attachment = item.optString("attachment").takeIf { it.isNotBlank() }
                    if (text.isEmpty() && attachment == null) continue
                    add(StoredMessage(item.optBoolean("fromUser", false), text, attachment))
                }
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    // ----------------------------------------------------------------- title

    private fun titleFor(text: String): String {
        val collapsed = text.replace(Regex("\\s+"), " ").trim()
        if (collapsed.isEmpty()) return INITIAL_TITLE
        if (collapsed.length <= MAX_TITLE_CHARS) return collapsed
        return collapsed.take(MAX_TITLE_CHARS).trimEnd() + "…"
    }
}
