package dev.jude.assistant.conversation

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone


/**
 * Plain-text transcript for Intent.ACTION_SEND. Every turn gets a role label, the conversation
 * timestamp is included when the store has one, and action badges become readable lines.
 */
object ConversationExport {

    fun build(
        title: String,
        updatedAt: Long,
        messages: List<StoredMessage>,
        locale: Locale = Locale.getDefault(),
        timeZone: TimeZone = TimeZone.getDefault(),
    ): String {
        val out = StringBuilder()
        out.append(title.trim().ifEmpty { "Conversation" }).append('\n')
        if (updatedAt > 0L) {
            out.append("Updated ").append(timestamp(updatedAt, locale, timeZone)).append('\n')
        }
        out.append('\n')
        for (message in messages) appendMessage(out, message)
        return out.toString().trimEnd() + "\n"
    }

    fun timestamp(
        at: Long,
        locale: Locale = Locale.getDefault(),
        timeZone: TimeZone = TimeZone.getDefault(),
    ): String = SimpleDateFormat("yyyy-MM-dd HH:mm", locale)
        .apply { this.timeZone = timeZone }
        .format(Date(at))

    private fun appendMessage(out: StringBuilder, message: StoredMessage) {
        val chip = message.chip
        val text = message.text.trim()
        val attachment = message.attachment
        if (chip == null && text.isEmpty() && attachment == null) return

        if (chip != null) {
            out.append(if (chip.ok) "Action (done): " else "Action (failed): ")
                .append(chip.text.trim())
            chip.detail?.summary?.trim()?.takeIf { it.isNotEmpty() }?.let {
                out.append(" — ").append(it)
            }
            out.append('\n')
            return
        }

        out.append(if (message.fromUser) "You:" else "Jude:").append('\n')
        if (text.isNotEmpty()) out.append(text).append('\n')
        if (attachment != null) {
            out.append("[Attachment: ").append(attachment.name)
            attachment.mime?.takeIf { it.isNotBlank() }?.let { out.append(", ").append(it) }
            out.append("]\n")
        }
        out.append('\n')
    }
}
