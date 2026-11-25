package dev.jude.assistant

/**
 * What the user can do with a reminder that has already fired. Kept free of Android types so the
 * action contract, snooze delay, and PendingIntent request codes stay unit-testable.
 */
object ReminderActions {

    /** Removes the fired notification. A repeating alarm already advanced when it fired. */
    const val ACTION_DISMISS = "dev.jude.assistant.action.DISMISS_REMINDER"

    /** Re-arms the same reminder for [SNOOZE_MINUTES] from now and removes the notification. */
    const val ACTION_SNOOZE = "dev.jude.assistant.action.SNOOZE_REMINDER"

    const val SNOOZE_MINUTES = 10

    private const val SNOOZE_MILLIS = SNOOZE_MINUTES * 60_000L

    /** Dismiss and snooze share a reminder id but must never share a PendingIntent. */
    enum class Action(val extra: String, private val salt: Int) {
        DISMISS(ACTION_DISMISS, 0x2D1FF1C5),
        SNOOZE(ACTION_SNOOZE, 0x7A0E5E11),
        ;

        fun requestCode(id: Long): Int = mixedCode(id) xor salt
    }

    fun parse(action: String?): Action? = when (action) {
        ACTION_DISMISS -> Action.DISMISS
        ACTION_SNOOZE -> Action.SNOOZE
        else -> null
    }

    fun snoozeAt(now: Long): Long = now + SNOOZE_MILLIS

    /**
     * A snoozed copy keeps kind, label, and the repeating fields. For a repeating alarm the next
     * firing advances from hour/minute/days again, so the normal schedule is restored after one
     * snooze rather than replaced by a 24-hour-repeat-at-snooze-time alarm.
     */
    fun snoozed(reminder: Reminder, now: Long): Reminder =
        reminder.copy(triggerAt = snoozeAt(now))

    /** Request code for the full-screen alarm activity, distinct from both notification actions. */
    fun activityRequestCode(id: Long): Int = mixedCode(id) xor 0x51A9C3E7

    /**
     * Spreads the 64-bit reminder id over the 32-bit request-code space. A collision would only
     * replace an equally old PendingIntent; ids allocated in sequence do not collide in practice.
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
