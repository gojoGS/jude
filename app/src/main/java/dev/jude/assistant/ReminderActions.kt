package dev.jude.assistant

import android.app.NotificationManager
import android.content.Context
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Timers and alarms owned by Jude (AlarmManager + reminder store), so they work with the screen off
 * and survive a reboot, unlike the Clock intents used before.
 */
class ReminderTools(context: Context) {

    private val context = context.applicationContext
    private val reminders = ReminderStore(this.context)
    private val scheduler = ReminderScheduler(this.context)

    fun setTimer(args: TimerArgsData): ActionResult {
        val seconds = args.seconds
        if (seconds <= 0) return ActionResult(false, "Timer length must be at least one second.")
        if (seconds > 86400) return ActionResult(false, "Timers can run for at most 24 hours.")
        val label = args.label.trim().take(80)
        val now = System.currentTimeMillis()
        val reminder = Reminder(
            id = reminders.nextId(),
            kind = "timer",
            triggerAt = now + seconds * 1000L,
            label = label,
            createdAt = now,
        )
        reminders.add(reminder)
        val scheduled = scheduler.schedule(reminder)
        if (!scheduled.scheduled) {
            reminders.remove(reminder.id)
            return ActionResult(false, "Android refused to schedule the timer.")
        }
        val warning = if (!notificationsEnabled()) {
            " Notifications are off, so it will not alert you."
        } else if (!scheduled.exact) {
            " Exact alarms are off for Jude, so it may fire a little late."
        } else {
            ""
        }
        return ActionResult(
            true,
            "Timer set for ${duration(seconds.toLong())}.$warning",
            TimerResultData(
                id = reminder.id,
                kind = "timer",
                triggerAt = reminder.triggerAt,
                exact = scheduled.exact,
                notifications = notificationsEnabled(),
            ),
        )
    }

    fun setAlarm(args: AlarmArgsData): ActionResult {
        val hour = args.hour
        val minute = args.minute
        if (hour !in 0..23 || minute !in 0..59) {
            return ActionResult(false, "Alarm needs an hour from 0 to 23 and a minute from 0 to 59.")
        }
        val label = args.label.trim().take(80)
        val days = ArrayList<Int>()
        for (day in args.days) {
            if (day !in 1..7) return ActionResult(false, "Alarm days must be 1 (Sunday) to 7 (Saturday).")
            days.add(day)
        }
        val now = System.currentTimeMillis()
        val triggerAt = ReminderScheduler.nextAlarmTime(hour, minute, days.toSet(), now)
        val reminder = Reminder(
            id = reminders.nextId(),
            kind = "alarm",
            triggerAt = triggerAt,
            label = label,
            days = days,
            hour = hour,
            minute = minute,
            createdAt = now,
        )
        reminders.add(reminder)
        val scheduled = scheduler.schedule(reminder)
        if (!scheduled.scheduled) {
            reminders.remove(reminder.id)
            return ActionResult(false, "Android refused to schedule the alarm.")
        }
        val time = String.format(Locale.US, "%02d:%02d", hour, minute)
        val repeat = if (days.isEmpty()) "" else " Repeating ${dayNames(days)}."
        val warning = if (!notificationsEnabled()) {
            " Notifications are off, so it will not alert you."
        } else if (!scheduled.exact) {
            " Exact alarms are off for Jude, so it may fire a little late."
        } else {
            ""
        }
        return ActionResult(
            true,
            "Alarm set for $time.$repeat$warning",
            AlarmResultData(
                id = reminder.id,
                kind = "alarm",
                triggerAt = reminder.triggerAt,
                hour = hour,
                minute = minute,
                days = days,
                exact = scheduled.exact,
                notifications = notificationsEnabled(),
            ),
        )
    }

    fun listReminders(): ActionResult {
        val all = reminders.all()
        if (all.isEmpty()) return ActionResult(true, "There are no timers or alarms.")
        val items = all.map { reminder ->
            ReminderItemData(
                id = reminder.id,
                kind = reminder.kind,
                triggerAt = reminder.triggerAt,
                at = formatReminderTime(reminder),
                label = reminder.label,
                days = reminder.days,
            )
        }
        return ActionResult(
            true,
            "You have ${all.size} reminder${if (all.size == 1) "" else "s"}.",
            RemindersResultData(items),
        )
    }

    fun cancelReminder(args: CancelReminderArgsData): ActionResult {
        val id = args.id
        if (id <= 0) return ActionResult(false, "A reminder id is required.")
        val reminder = reminders.get(id) ?: return ActionResult(false, "No reminder has id $id.")
        scheduler.cancel(id)
        reminders.remove(id)
        return ActionResult(true, "Cancelled ${formatReminderTime(reminder)} reminder.")
    }

    private fun formatReminderTime(reminder: Reminder): String {
        val pattern = if (reminder.kind == "alarm") "EEE HH:mm" else "HH:mm"
        return SimpleDateFormat(pattern, Locale.getDefault()).format(Date(reminder.triggerAt))
    }

    private fun dayNames(days: List<Int>): String = days.joinToString(", ") {
        when (it) {
            Calendar.SUNDAY -> "Sun"
            Calendar.MONDAY -> "Mon"
            Calendar.TUESDAY -> "Tue"
            Calendar.WEDNESDAY -> "Wed"
            Calendar.THURSDAY -> "Thu"
            Calendar.FRIDAY -> "Fri"
            Calendar.SATURDAY -> "Sat"
            else -> "?"
        }
    }

    private fun notificationsEnabled(): Boolean =
        context.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() ?: true

    private fun duration(seconds: Long): String {
        val hours = seconds / 3600
        val minutes = (seconds % 3600) / 60
        val secs = seconds % 60
        return when {
            hours > 0 -> "${hours}h ${minutes}m"
            minutes > 0 -> "${minutes}m" + if (secs > 0) " ${secs}s" else ""
            else -> "${secs}s"
        }
    }
}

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
