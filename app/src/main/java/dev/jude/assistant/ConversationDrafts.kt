package dev.jude.assistant

import android.content.Context
import android.content.SharedPreferences


/**
 * Composer drafts kept on this phone only, in SharedPreferences (file `jude_drafts`).
 *
 * One key per conversation id holds the text that was left in the composer, so leaving a thread
 * or the app does not throw away something the user typed. A draft is never part of a
 * [Conversation]: it is not in the transcript JSON, not in [ConversationSync], and not sent to the
 * backend. A blank draft removes the key, so "has a draft" means exactly "the composer holds
 * text".
 */
object ConversationDrafts {

    private const val PREFS = "jude_drafts"

    /** Longest text kept. A draft is a note to self, not a transcript. */
    const val MAX_CHARS = 4000

    /** Characters of the first line shown on a conversation row. */
    private const val PREVIEW_CHARS = 40

    private val lock = Any()

    /** The stored draft, or null when this conversation has none. */
    fun draft(context: Context, conversationId: String): String? = synchronized(lock) {
        prefs(context).getString(conversationId, null)?.takeIf { it.isNotBlank() }
    }

    /** True when this conversation has a non-blank composer draft. */
    fun hasDraft(context: Context, conversationId: String): Boolean =
        draft(context, conversationId) != null

    /** Keeps the composer text for this conversation; blank (or whitespace-only) text clears it. */
    fun save(context: Context, conversationId: String, text: String) {
        if (conversationId.isBlank()) return
        synchronized(lock) {
            val kept = text.take(MAX_CHARS)
            val editor = prefs(context).edit()
            if (kept.isBlank()) {
                editor.remove(conversationId)
            } else {
                editor.putString(conversationId, kept)
            }
            editor.apply()
        }
    }

    fun clear(context: Context, conversationId: String) = save(context, conversationId, "")

    /**
     * First non-blank line of a draft, whitespace collapsed and cut to [maxChars] with an ellipsis,
     * for the conversation row. Pure so the cut is pinned by a unit test without a context.
     */
    fun preview(text: String, maxChars: Int = PREVIEW_CHARS): String {
        val line = text.lineSequence()
            .map { it.replace(Regex("\\s+"), " ").trim() }
            .firstOrNull { it.isNotEmpty() }
            .orEmpty()
        if (line.length <= maxChars) return line
        return line.take(maxChars).trimEnd() + "…"
    }

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
