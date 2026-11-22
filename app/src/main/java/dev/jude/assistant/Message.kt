package dev.jude.assistant

/** One rendered conversational turn. Assistant text is replaced in place while it streams. */
data class Message(
    val id: Long,
    val fromUser: Boolean,
    val text: String,
    val chip: ActionChip? = null,
)
