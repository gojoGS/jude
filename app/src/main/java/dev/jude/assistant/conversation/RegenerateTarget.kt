package dev.jude.assistant.conversation


/**
 * The user turn to resend when an assistant bubble is regenerated, plus the bubble's position
 * among assistant text turns counted from the end. The ordinal lets the store replace that exact
 * turn, even after older messages were trimmed from the cap.
 */
data class RegenerateTarget(
    val assistantId: Long,
    val userText: String,
    val attachment: AttachmentMeta?,
    val assistantOrdinalFromEnd: Int,
)

/** Pure lookup from a long-pressed assistant bubble back to the user turn that produced it. */
object RegenerateTargets {

    fun find(messages: List<Message>, assistantId: Long): RegenerateTarget? {
        val index = messages.indexOfFirst { it.id == assistantId }
        if (index <= 0) return null
        val assistant = messages[index]
        if (assistant.fromUser || assistant.chip != null) return null

        val user = (index - 1 downTo 0)
            .firstOrNull { messages[it].fromUser }
            ?.let { messages[it] }
            ?: return null
        if (user.text.isBlank() && user.attachment == null) return null

        var ordinal = 0
        for (position in messages.lastIndex downTo index) {
            val message = messages[position]
            if (!message.fromUser && message.chip == null) ordinal++
        }
        return RegenerateTarget(
            assistantId = assistantId,
            userText = user.text,
            attachment = user.attachment,
            assistantOrdinalFromEnd = ordinal,
        )
    }
}
