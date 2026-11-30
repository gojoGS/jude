package dev.jude.assistant.reminders

import android.app.NotificationManager
import android.content.Context
import dev.jude.assistant.actions.ActionResult
import dev.jude.contracts.AlarmResult
import dev.jude.contracts.CancelReminderArgs
import dev.jude.contracts.ReminderAddArgs
import dev.jude.contracts.ReminderChangeResult
import dev.jude.contracts.ReminderDoneArgs
import dev.jude.contracts.ReminderItem
import dev.jude.contracts.ReminderListArgs
import dev.jude.contracts.ReminderListResult
import dev.jude.contracts.ReminderTaskItem
import dev.jude.contracts.ReminderUpdateArgs
import dev.jude.contracts.RemindersResult
import dev.jude.contracts.SetAlarmArgs
import dev.jude.contracts.SetTimerArgs
import dev.jude.contracts.TimerResult
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.ZoneId
import java.util.Calendar
import java.util.Date
import java.util.Locale


/**
 * Timers, alarms, and tasks owned by Jude (AlarmManager + reminder store), so they work with the
 * screen off and survive a reboot, unlike the Clock intents used before.
 */
class ReminderTools(context: Context) {

    private val context = context.applicationContext
    private val reminders = ReminderStore(this.context)
    private val scheduler = ReminderScheduler(this.context)

    private val zone: ZoneId get() = ZoneId.systemDefault()

    fun setTimer(args: SetTimerArgs): ActionResult {
        val seconds = args.seconds
        if (seconds <= 0) return ActionResult(false, "Timer length must be at least one second.")
        if (seconds > 86400) return ActionResult(false, "Timers can run for at most 24 hours.")
        val label = args.label.trim().take(80)
        val now = System.currentTimeMillis()
        val reminder = Reminder(
            id = reminders.nextId(),
            kind = ReminderLogic.KIND_TIMER,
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
            TimerResult(
                id = reminder.id,
                kind = "timer",
                triggerAt = reminder.triggerAt,
                exact = scheduled.exact,
                notifications = notificationsEnabled(),
            ),
        )
    }

    fun setAlarm(args: SetAlarmArgs): ActionResult {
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
            kind = ReminderLogic.KIND_ALARM,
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
            AlarmResult(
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

    /**
     * Adds a reminder or task with a note and an optional repeat. The due time is exact when
     * [ReminderAddArgs.dueAt] carries an offset, otherwise [ReminderAddArgs.inMinutes]
     * counts forward from now in the phone's own timezone.
     */
    fun addReminder(args: ReminderAddArgs): ActionResult {
        val text = ReminderLogic.normalizeText(args.text)
            ?: return ActionResult(false, "A reminder needs 1 to ${ReminderLogic.MAX_TEXT} characters.")
        if (args.note.length > ReminderLogic.MAX_NOTE) {
            return ActionResult(
                false,
                "A reminder note can be at most ${ReminderLogic.MAX_NOTE} characters.",
            )
        }
        val kind = ReminderLogic.normalizeKind(args.kind)
            ?: return ActionResult(false, "Reminder kind must be timer, alarm, or task.")
        val days = ReminderLogic.normalizeDays(args.days)
            ?: return ActionResult(false, "Days must be 1 (Sunday) to 7 (Saturday).")

        val now = System.currentTimeMillis()
        val due = ReminderLogic.parseDueAt(args.dueAt, args.inMinutes, now).getOrElse {
            return ActionResult(false, it.message ?: "Invalid due time.")
        }
        val local = Instant.ofEpochMilli(due).atZone(zone)
        val base = Reminder(
            id = reminders.nextId(),
            kind = kind,
            triggerAt = due,
            label = text,
            note = args.note.trim(),
            days = days,
            hour = if (days.isEmpty()) -1 else local.hour,
            minute = if (days.isEmpty()) -1 else local.minute,
            createdAt = now,
        )
        val reminder = withNextOccurrence(base, now)
        reminders.add(reminder)
        val armed = arm(reminder)
        if (armed == null) {
            reminders.remove(reminder.id)
            return ActionResult(false, "Android refused to schedule the reminder.")
        }
        return ActionResult(
            true,
            "Reminder added for ${ReminderLogic.dueDescription(armed, now, zone)}.",
            changeResult(armed, now),
        )
    }

    /**
     * Lists reminders and tasks (timers stay in `list_reminders`). [ReminderListArgs.filter]
     * is today, upcoming, overdue, done, or all, in the same grouping the Knowledge tab uses.
     */
    fun listTasks(args: ReminderListArgs): ActionResult {
        val filter = args.filter.trim().lowercase(Locale.US).ifEmpty { FILTER_ALL }
        val bucket = when (filter) {
            FILTER_TODAY -> ReminderLogic.Bucket.TODAY
            FILTER_UPCOMING -> ReminderLogic.Bucket.UPCOMING
            FILTER_OVERDUE -> ReminderLogic.Bucket.OVERDUE
            FILTER_DONE -> ReminderLogic.Bucket.DONE
            FILTER_ALL -> null
            else -> return ActionResult(
                false,
                "Filter must be today, upcoming, overdue, done, or all.",
            )
        }
        val limit = (args.limit ?: 20).coerceIn(1, 100)
        val now = System.currentTimeMillis()
        val tagged = reminders.all().filter { it.kind != ReminderLogic.KIND_TIMER }
        val grouped = ReminderLogic.group(tagged, now, zone)
        val selected = bucket?.let(grouped::bucket) ?: tagged.sortedBy { it.triggerAt }
        val shown = selected.take(limit)
        val items = shown.map { reminder ->
            ReminderTaskItem(
                id = reminder.id,
                text = reminder.label,
                note = reminder.note,
                dueAt = reminder.triggerAt,
                at = ReminderLogic.dueDescription(reminder, now, zone),
                kind = reminder.kind,
                done = reminder.done,
            )
        }
        val message = if (selected.isEmpty()) {
            "No reminders or tasks."
        } else {
            "You have ${selected.size} reminder${if (selected.size == 1) "" else "s"} or task" +
                "${if (selected.size == 1) "" else "s"}."
        }
        return ActionResult(true, message, ReminderListResult(items))
    }

    /** Edits text, note, due time, repeat days, or the done state of one stored reminder. */
    /** Applies every supplied field, or names the first one that cannot be used. */
    private sealed interface Edit {
        data class Rejected(val message: String) : Edit
        data class Applied(val reminder: Reminder, val changed: Boolean) : Edit
    }

    private fun applyEdits(current: Reminder, args: ReminderUpdateArgs, now: Long): Edit {
        var updated = current
        var changed = false
        args.text?.let { raw ->
            val text = ReminderLogic.normalizeText(raw)
                ?: return Edit.Rejected(
                    "A reminder needs 1 to ${ReminderLogic.MAX_TEXT} characters.",
                )
            updated = updated.copy(label = text)
            changed = true
        }
        args.note?.let { note ->
            if (note.length > ReminderLogic.MAX_NOTE) {
                return Edit.Rejected(
                    "A reminder note can be at most ${ReminderLogic.MAX_NOTE} characters.",
                )
            }
            updated = updated.copy(note = note.trim())
            changed = true
        }
        if (args.dueAt != null || args.inMinutes != null) {
            val due = ReminderLogic.parseDueAt(args.dueAt.orEmpty(), args.inMinutes, now).getOrElse {
                return Edit.Rejected(it.message ?: "Invalid due time.")
            }
            updated = updated.copy(triggerAt = due, lastFiredAt = 0L, done = false, completedAt = 0L)
            changed = true
        }
        args.days?.let { days ->
            val distinct = ReminderLogic.normalizeDays(days)
                ?: return Edit.Rejected("Days must be 1 (Sunday) to 7 (Saturday).")
            val local = Instant.ofEpochMilli(updated.triggerAt).atZone(zone)
            updated = if (distinct.isEmpty()) {
                updated.copy(days = emptyList(), hour = -1, minute = -1)
            } else {
                updated.copy(days = distinct, hour = local.hour, minute = local.minute)
            }
            changed = true
        }
        args.done?.let { done ->
            updated = ReminderLogic.markDone(updated, done, now)
            changed = true
        }
        return Edit.Applied(updated, changed)
    }

    fun updateReminder(args: ReminderUpdateArgs): ActionResult {
        if (args.id <= 0L) return ActionResult(false, "A reminder id is required.")
        val current = reminders.get(args.id)
            ?: return ActionResult(false, "No reminder has id ${args.id}.")

        val now = System.currentTimeMillis()
        val applied = when (val edit = applyEdits(current, args, now)) {
            is Edit.Rejected -> return ActionResult(false, edit.message)
            is Edit.Applied -> edit
        }
        if (!applied.changed) return ActionResult(false, "Nothing to update.")

        var updated = applied.reminder
        if (!updated.done) updated = withNextOccurrence(updated, now)
        scheduler.cancel(current.id)
        reminders.update(updated)
        val armed = arm(updated)
        if (armed == null) return ActionResult(false, "Android refused to schedule the reminder.")
        return ActionResult(
            true,
            "Updated ${ReminderLogic.summary(armed, now, zone)}.",
            changeResult(armed, now),
        )
    }

    /** Sets the done state explicitly; done reminders stay stored under Done and are not armed. */
    fun doneReminder(args: ReminderDoneArgs): ActionResult {
        if (args.id <= 0L) return ActionResult(false, "A reminder id is required.")
        val current = reminders.get(args.id)
            ?: return ActionResult(false, "No reminder has id ${args.id}.")
        val now = System.currentTimeMillis()
        var updated = ReminderLogic.markDone(current, args.done, now)
        if (!updated.done) updated = withNextOccurrence(updated, now)
        scheduler.cancel(current.id)
        reminders.update(updated)
        val armed = arm(updated)
        if (armed == null && !updated.done) {
            return ActionResult(false, "Android refused to schedule the reminder.")
        }
        val title = updated.label.trim().ifEmpty { "the reminder" }
        val message = if (updated.done) "Marked \"$title\" done." else "Reopened \"$title\"."
        return ActionResult(true, message, changeResult(updated, now))
    }

    fun listReminders(): ActionResult {
        // Tasks have their own tool and their own grouping; this stays the timer/alarm view.
        val now = System.currentTimeMillis()
        val all = reminders.all().filter {
            it.kind != ReminderLogic.KIND_TASK && !it.done && it.triggerAt > now
        }
        if (all.isEmpty()) return ActionResult(true, "There are no timers or alarms.")
        val items = all.map { reminder ->
            ReminderItem(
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
            RemindersResult(items),
        )
    }

    fun cancelReminder(args: CancelReminderArgs): ActionResult {
        val id = args.id
        if (id <= 0) return ActionResult(false, "A reminder id is required.")
        val reminder = reminders.get(id) ?: return ActionResult(false, "No reminder has id $id.")
        scheduler.cancel(id)
        reminders.remove(id)
        return ActionResult(true, "Cancelled ${formatReminderTime(reminder)} reminder.")
    }

    /**
     * Arms [reminder] at [ReminderLogic.nextSchedule] and returns the stored copy, or null when
     * Android refuses. A done reminder is only cancelled; it is never armed.
     */
    private fun arm(reminder: Reminder): Reminder? {
        if (reminder.done) {
            scheduler.cancel(reminder.id)
            return reminder
        }
        val now = System.currentTimeMillis()
        val at = ReminderLogic.nextSchedule(reminder, now, zone)
        if (at == null) {
            scheduler.cancel(reminder.id)
            return reminder
        }
        val effective = if (at == reminder.triggerAt) reminder else reminder.copy(triggerAt = at)
        if (effective != reminder) reminders.update(effective)
        return if (scheduler.schedule(effective).scheduled) effective else null
    }

    private fun withNextOccurrence(reminder: Reminder, now: Long): Reminder {
        if (!ReminderLogic.isRepeating(reminder)) return reminder
        val next = ReminderLogic.nextOccurrence(reminder, now, zone) ?: return reminder
        return reminder.copy(triggerAt = next)
    }

    private fun changeResult(reminder: Reminder, now: Long): ReminderChangeResult =
        ReminderChangeResult(
            id = reminder.id,
            text = reminder.label,
            note = reminder.note,
            dueAt = reminder.triggerAt,
            at = ReminderLogic.dueDescription(reminder, now, zone),
            kind = reminder.kind,
            done = reminder.done,
        )

    private fun formatReminderTime(reminder: Reminder): String {
        val pattern = if (reminder.kind == ReminderLogic.KIND_TIMER) "HH:mm" else "EEE HH:mm"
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

    companion object {
        const val FILTER_ALL = "all"
        const val FILTER_TODAY = "today"
        const val FILTER_UPCOMING = "upcoming"
        const val FILTER_OVERDUE = "overdue"
        const val FILTER_DONE = "done"
    }
}

/**
 * What the user can do with a reminder that has already fired. Kept free of Android types so the
 * action contract, snooze delay, done semantics, and PendingIntent request codes stay unit-testable.
 */
object ReminderActions {

    /** Marks a one-shot reminder done; a repeating reminder keeps its series. */
    const val ACTION_DONE = "dev.jude.assistant.action.DONE_REMINDER"

    /** Pre-model notifications used Dismiss with the same meaning as Done; keep it working. */
    const val ACTION_DISMISS = "dev.jude.assistant.action.DISMISS_REMINDER"

    /** Re-arms the same reminder for [SNOOZE_MINUTES] from now and removes the notification. */
    const val ACTION_SNOOZE = "dev.jude.assistant.action.SNOOZE_REMINDER"

    const val SNOOZE_MINUTES = 10

    private const val SNOOZE_MILLIS = SNOOZE_MINUTES * 60_000L

    /** Done and snooze share a reminder id but must never share a PendingIntent. */
    enum class Action(val extra: String, private val salt: Int) {
        DONE(ACTION_DONE, 0x2D1FF1C5),
        SNOOZE(ACTION_SNOOZE, 0x7A0E5E11),
        ;

        fun requestCode(id: Long): Int = mixedCode(id) xor salt
    }

    fun parse(action: String?): Action? = when (action) {
        ACTION_DONE, ACTION_DISMISS -> Action.DONE
        ACTION_SNOOZE -> Action.SNOOZE
        else -> null
    }

    fun snoozeAt(now: Long): Long = now + SNOOZE_MILLIS

    /**
     * A snoozed copy keeps kind, label, note, and the repeating fields. For a repeating reminder
     * the next firing advances from hour/minute/days again, so the normal schedule is restored
     * after one snooze rather than replaced by a 24-hour-repeat-at-snooze-time reminder.
     */
    fun snoozed(reminder: Reminder, now: Long): Reminder =
        ReminderLogic.snooze(reminder, now, SNOOZE_MINUTES)

    /** The notification Done action: completes a one-shot, skips one firing of a series. */
    fun notificationDone(reminder: Reminder, now: Long): Reminder =
        ReminderLogic.notificationDone(reminder, now)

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
