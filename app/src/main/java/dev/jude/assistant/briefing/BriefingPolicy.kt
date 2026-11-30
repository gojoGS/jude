package dev.jude.assistant.briefing


/**
 * Pure decisions and identities for briefings: skip rules, notification and alarm codes, the
 * dedicated conversation id, and the strings the notification shows. No Android and no network,
 * so all of it stays unit-testable.
 */
object BriefingPolicy {

    /** A second delivery of the same briefing inside this window is skipped. */
    const val DELIVERY_WINDOW_MS = 10 * 60_000L

    const val PREVIEW_CHARS = 180

    private const val MAX_TITLE_CHARS = 60

    private const val SPEECH_CHARS = 1200

    private val DAY_SHORT = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

    private val WHITESPACE = Regex("\\s+")

    /** True while a delivery for this briefing is recent enough that a second one is spam. */
    fun deliveredRecently(now: Long, lastDeliveredAt: Long?): Boolean =
        lastDeliveredAt != null && now - lastDeliveredAt < DELIVERY_WINDOW_MS

    /** Why a firing would be skipped before any network work. Null means it may run. */
    enum class SkipReason(val detail: String) {
        FEATURE_OFF("Briefings are paused"),
        DISABLED("This briefing is switched off"),
        ALREADY_RUNNING("Another briefing is already running"),
        RECENT_DELIVERY("Already delivered in the last 10 minutes"),
    }

    /**
     * Order matters: a paused feature and a switched-off briefing must stay silent, one run is
     * allowed at a time, and a repeat inside the delivery window never posts twice.
     */
    fun skipReason(
        masterEnabled: Boolean,
        briefingEnabled: Boolean,
        running: Boolean,
        now: Long,
        lastDeliveredAt: Long?,
    ): SkipReason? = when {
        !masterEnabled -> SkipReason.FEATURE_OFF
        !briefingEnabled -> SkipReason.DISABLED
        running -> SkipReason.ALREADY_RUNNING
        deliveredRecently(now, lastDeliveredAt) -> SkipReason.RECENT_DELIVERY
        else -> null
    }

    /** One conversation per briefing, so each brief has its own history and OpenCode session. */
    fun conversationId(briefingId: Long): String = "briefing-$briefingId"

    fun conversationTitle(name: String, prompt: String = ""): String {
        val collapsed = sequenceOf(name, prompt)
            .map { it.replace(WHITESPACE, " ").trim() }
            .firstOrNull { it.isNotEmpty() }
            ?: return "Briefing"
        val clipped = if (collapsed.length <= MAX_TITLE_CHARS) {
            collapsed
        } else {
            collapsed.take(MAX_TITLE_CHARS).trimEnd() + "…"
        }
        return "Briefing · $clipped"
    }

    fun preview(text: String, limit: Int = PREVIEW_CHARS): String {
        val collapsed = text.replace(WHITESPACE, " ").trim()
        if (collapsed.isEmpty()) return ""
        if (collapsed.length <= limit) return collapsed
        return collapsed.take(limit).trimEnd() + "…"
    }

    /** Spoken text is the same reply, capped: background playback must not run for minutes. */
    fun speechText(text: String): String = text.trim().take(SPEECH_CHARS)

    fun speakAllowed(speak: Boolean, text: String, quietHours: Boolean): Boolean =
        speak && text.isNotBlank() && !quietHours

    fun daysLabel(days: Set<Int>): String = when {
        days.isEmpty() -> "No days"
        days.size == 7 -> "Every day"
        days == (1..5).toSet() -> "Mon–Fri"
        else -> days.sorted().joinToString(", ") { DAY_SHORT[it - 1] }
    }

    fun timeLabel(hour: Int, minute: Int): String =
        "%02d:%02d".format(hour.coerceIn(0, 23), minute.coerceIn(0, 59))

    // ----------------------------------------------------------- identities

    /** Alarm request code for a briefing's next firing, distinct from every reminder code. */
    fun alarmRequestCode(id: Long): Int = mixedCode(id) xor 0x4B1EF00D

    /** Result notification id; progress uses its own fixed id in [BriefingNotifier]. */
    fun notificationId(id: Long): Int = mixedCode(id) xor 0x51E79A03

    /** PendingIntent for the notification body. */
    fun activityRequestCode(id: Long): Int = mixedCode(id) xor 0x63A19E2B

    /** PendingIntent for the "Talk" action; never shares an identity with the body. */
    fun actionRequestCode(id: Long): Int = mixedCode(id) xor 0x1D2E4C6A

    /**
     * Same 64-to-32-bit spread as [ReminderActions] (private there), with its own salts so a
     * briefing alarm can never replace a reminder or a snooze action.
     */
    private fun mixedCode(id: Long): Int {
        var value = id
        value = value xor (value ushr 33)
        value *= -0xae502812aa7333L
        value = value xor (value ushr 29)
        value *= -0x3b314601e57a13adL
        value = value xor (value ushr 32)
        return value.toInt()
    }
}
