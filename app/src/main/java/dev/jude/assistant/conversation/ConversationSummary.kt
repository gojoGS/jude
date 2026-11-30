package dev.jude.assistant.conversation

/**
 * One row of the chats list: metadata and counts, never the transcript.
 *
 * The list only ever draws a title, a pin state, a "3 messages · 14:05" subtitle, and a timestamp.
 * Loading whole [Conversation]s for that made the list read every message the phone holds, so the
 * store answers the summary query instead and the transcript is read only when a thread is opened.
 */
data class ConversationSummary(
    val id: String,
    val title: String,
    val titleOverride: String?,
    val updatedAt: Long,
    val pinned: Boolean,
    /** Every transcript row, including action chips. */
    val rowCount: Int,
    /** User and assistant turns, which is what the subtitle counts. */
    val turnCount: Int,
) {

    /** The thread has at least one row; a chip-only thread is not an empty draft. */
    val hasRows: Boolean get() = rowCount > 0
}
