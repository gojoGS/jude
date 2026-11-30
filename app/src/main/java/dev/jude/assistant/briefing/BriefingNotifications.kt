package dev.jude.assistant.briefing

import dev.jude.assistant.automation.NotificationRule
import dev.jude.assistant.automation.NotificationRuleMatch

/** One active notification reduced to what a briefing prompt can show. */
data class BriefingNotificationItem(
    val packageName: String,
    val sender: String,
    val app: String,
    val title: String,
    val text: String,
)

/**
 * The optional notification summary appended to a briefing prompt. Muted apps and senders never
 * reach the model, and the block is bounded so a chatty phone cannot crowd out the user's prompt.
 */
object BriefingNotifications {

    const val MAX_ITEMS = 12

    private const val MAX_TITLE_CHARS = 80

    private const val MAX_TEXT_CHARS = 160

    private val WHITESPACE = Regex("\\s+")

    /** Drops muted entries, clips each field, and keeps the newest entries the caller passed first. */
    fun visible(
        items: List<BriefingNotificationItem>,
        rules: List<NotificationRule>,
    ): List<BriefingNotificationItem> = items
        .filterNot { NotificationRuleMatch.isMuted(rules, it.packageName, it.sender) }
        .take(MAX_ITEMS)
        .mapNotNull { item ->
            val title = clip(item.title, MAX_TITLE_CHARS)
            val text = clip(item.text, MAX_TEXT_CHARS)
            val app = item.app.trim().ifEmpty { item.packageName }
            if (title.isEmpty() && text.isEmpty()) null else item.copy(app = app, title = title, text = text)
        }

    /**
     * The user's prompt followed by the visible summary. No visible notifications means the prompt
     * is returned unchanged, so a phone without notification access behaves exactly as before.
     */
    fun prompt(prompt: String, items: List<BriefingNotificationItem>): String {
        if (items.isEmpty()) return prompt
        val lines = items.map { item ->
            val heading = listOf(item.app, item.title)
                .filter { it.isNotBlank() }
                .joinToString(": ")
            if (item.text.isBlank()) "- $heading" else "- $heading — ${item.text}"
        }
        return prompt.trimEnd() +
            "\n\nActive notifications on the phone right now (muted apps excluded):\n" +
            lines.joinToString("\n")
    }

    private fun clip(value: String, limit: Int): String {
        val collapsed = value.replace(WHITESPACE, " ").trim()
        if (collapsed.length <= limit) return collapsed
        return collapsed.take(limit - 1).trimEnd() + "…"
    }
}
