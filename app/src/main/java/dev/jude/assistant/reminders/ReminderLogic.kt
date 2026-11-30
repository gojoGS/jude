package dev.jude.assistant.reminders

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale


/**
 * Time and grouping rules for reminders and tasks. Deliberately free of Android imports so the
 * recurrence, snooze, done, and grouping branches run as plain JVM unit tests.
 */
object ReminderLogic {

    const val KIND_TIMER = "timer"
    const val KIND_ALARM = "alarm"
    const val KIND_TASK = "task"

    const val MAX_TEXT = 200
    const val MAX_NOTE = 1000
    const val MAX_IN_MINUTES = 525_600

    enum class Bucket { TODAY, UPCOMING, OVERDUE, DONE }

    /** Four display buckets, each in the order the Knowledge section shows it. */
    data class Grouped(
        val today: List<Reminder> = emptyList(),
        val upcoming: List<Reminder> = emptyList(),
        val overdue: List<Reminder> = emptyList(),
        val done: List<Reminder> = emptyList(),
    ) {
        fun all(): List<Reminder> = today + upcoming + overdue + done

        fun bucket(bucket: Bucket): List<Reminder> = when (bucket) {
            Bucket.TODAY -> today
            Bucket.UPCOMING -> upcoming
            Bucket.OVERDUE -> overdue
            Bucket.DONE -> done
        }
    }

    /** A reminder repeats only when days and a valid clock time are both present. */
    fun isRepeating(reminder: Reminder): Boolean =
        reminder.days.isNotEmpty() && reminder.hour in 0..23 && reminder.minute in 0..59

    // ------------------------------------------------------------ validation

    /** Trimmed text when it is 1..200 characters, otherwise null. */
    fun normalizeText(text: String): String? =
        text.trim().takeIf { it.isNotEmpty() && it.length <= MAX_TEXT }

    /** `timer`, `alarm`, or `task`; an empty kind means task. Null when the kind is unknown. */
    fun normalizeKind(kind: String): String? {
        val value = kind.trim().lowercase(Locale.US).ifEmpty { KIND_TASK }
        return value.takeIf { it == KIND_TIMER || it == KIND_ALARM || it == KIND_TASK }
    }

    /** Distinct days when every value is 1..7, otherwise null. */
    fun normalizeDays(days: List<Int>): List<Int>? {
        val distinct = days.distinct()
        return distinct.takeIf { values -> values.all { it in 1..7 } }
    }

    /**
     * The due time from an absolute RFC3339 value with an offset or a relative minute count. A
     * present [dueAt] wins; using both is not ambiguous. Result carries the user-facing reason.
     */
    fun parseDueAt(dueAt: String, inMinutes: Int?, now: Long): Result<Long> {
        if (dueAt.isNotBlank()) {
            val parsed = runCatching {
                OffsetDateTime.parse(dueAt.trim()).toInstant().toEpochMilli()
            }.getOrNull()
            return if (parsed == null) {
                Result.failure(
                    IllegalArgumentException(
                        "dueAt must be RFC3339 with an offset, e.g. 2026-11-26T17:00:00+01:00.",
                    ),
                )
            } else {
                Result.success(parsed)
            }
        }
        if (inMinutes == null) {
            return Result.failure(
                IllegalArgumentException("Give a due time as dueAt (RFC3339 with offset) or inMinutes."),
            )
        }
        if (inMinutes !in 1..MAX_IN_MINUTES) {
            return Result.failure(
                IllegalArgumentException("inMinutes must be between 1 and $MAX_IN_MINUTES."),
            )
        }
        return Result.success(now + inMinutes * 60_000L)
    }

    /**
     * The next firing strictly after [now]. A one-shot reminder returns its trigger time only while
     * it is still ahead; a done reminder has no next occurrence. A repeating reminder advances by
     * its local day and clock time, so a snooze never replaces the series with a daily repeat.
     */
    fun nextOccurrence(reminder: Reminder, now: Long, zone: ZoneId): Long? {
        if (reminder.done) return null
        if (!isRepeating(reminder)) return reminder.triggerAt.takeIf { it > now }

        val days = reminder.days.filter { it in 1..7 }.distinct()
        if (days.isEmpty()) return null
        val time = LocalTime.of(reminder.hour, reminder.minute)
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        for (offset in 0..7) {
            val candidate = today.plusDays(offset.toLong()).atTime(time).atZone(zone)
            if (candidate.toInstant().toEpochMilli() <= now) continue
            if (dayConstant(candidate.toLocalDate()) in days) {
                return candidate.toInstant().toEpochMilli()
            }
        }
        return null
    }

    /**
     * When AlarmManager should be armed, or null when nothing should fire: a done reminder, a
     * one-shot that already fired and was never rescheduled, or a repeating reminder with no valid
     * day. A missed one-shot fires shortly after boot instead of being lost.
     */
    fun nextSchedule(reminder: Reminder, now: Long, zone: ZoneId): Long? {
        if (reminder.done) return null
        if (isRepeating(reminder)) return nextOccurrence(reminder, now, zone)
        if (reminder.lastFiredAt > 0L && reminder.triggerAt <= now) return null
        return if (reminder.triggerAt > now) reminder.triggerAt else now + 2_000L
    }

    fun snooze(reminder: Reminder, now: Long, minutes: Int): Reminder =
        reminder.copy(triggerAt = now + minutes.coerceAtLeast(1) * 60_000L)

    /**
     * The Done action of a notification. A one-shot completes and stays visible under Done; a
     * repeating reminder has already advanced to its next occurrence when it fired, so Done only
     * dismisses this firing and the series keeps going.
     */
    fun notificationDone(reminder: Reminder, now: Long): Reminder =
        if (isRepeating(reminder)) {
            reminder.copy(lastFiredAt = now)
        } else {
            reminder.copy(done = true, completedAt = now, lastFiredAt = now)
        }

    /** The explicit done state used by the agent tool and the Knowledge checkbox. */
    fun markDone(reminder: Reminder, done: Boolean, now: Long): Reminder =
        if (done) {
            reminder.copy(done = true, completedAt = now)
        } else {
            reminder.copy(done = false, completedAt = 0L, lastFiredAt = 0L)
        }

    /** A repeating reminder advances after firing; a one-shot stays stored so Done can mark it. */
    fun afterFiring(reminder: Reminder, now: Long, zone: ZoneId): Reminder? {
        if (reminder.done) return null
        if (!isRepeating(reminder)) return reminder.copy(lastFiredAt = now)
        val next = nextOccurrence(reminder, now, zone) ?: return null
        return reminder.copy(triggerAt = next, lastFiredAt = now)
    }

    /**
     * Today is later today, Overdue is anything whose time has passed and is not done, Upcoming is
     * a future day, and Done is the completed state. Open items sort by time; done items show the
     * most recently completed first.
     */
    fun group(reminders: List<Reminder>, now: Long, zone: ZoneId): Grouped {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val open = mutableListOf<Reminder>()
        val done = mutableListOf<Reminder>()
        val overdue = mutableListOf<Reminder>()

        for (reminder in reminders) {
            when {
                reminder.done -> done.add(reminder)
                reminder.triggerAt < now -> overdue.add(reminder)
                else -> open.add(reminder)
            }
        }
        val dueToday = open.filter { dueDate(it, zone) == today }.sortedBy { it.triggerAt }
        val upcoming = open.filter { dueDate(it, zone) != today }.sortedBy { it.triggerAt }
        return Grouped(
            today = dueToday,
            upcoming = upcoming,
            overdue = overdue.sortedBy { it.triggerAt },
            done = done.sortedWith(
                compareByDescending<Reminder> { it.completedAt }.thenByDescending { it.triggerAt },
            ),
        )
    }

    /** Short line for a chip or a spoken confirmation, e.g. "Call landlord · today 17:00". */
    fun summary(reminder: Reminder, now: Long, zone: ZoneId): String =
        "${title(reminder)} · ${dueDescription(reminder, now, zone)}"

    /** The label, or the kind's plain name when the user did not give one. */
    fun title(reminder: Reminder): String =
        reminder.label.trim().ifEmpty { defaultTitle(reminder.kind) }

    /**
     * A local timestamp in the same words as a reminder row: "today 17:00", "tomorrow 07:00",
     * "Mon 07:00", or "Nov 30 07:00". The widget shares this so both surfaces name a time alike.
     */
    fun atDescription(at: Long, now: Long, zone: ZoneId): String {
        val target = Instant.ofEpochMilli(at).atZone(zone)
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val date = target.toLocalDate()
        val time = target.format(CLOCK)
        return when (date) {
            today -> "today $time"
            today.plusDays(1) -> "tomorrow $time"
            else -> if (date.isBefore(today.plusDays(7))) {
                "${target.format(WEEKDAY)} $time"
            } else {
                "${target.format(MONTH_DAY)} $time"
            }
        }
    }

    /** The time half of [summary], reused as the row subtitle in the Knowledge section. */
    fun dueDescription(reminder: Reminder, now: Long, zone: ZoneId): String = when {
        reminder.done -> "done"
        reminder.kind == KIND_TIMER -> countdown(reminder, now)
        isRepeating(reminder) -> "${repeatText(reminder.days)} at ${clock(reminder.hour, reminder.minute)}"
        reminder.triggerAt < now -> "overdue"
        else -> atDescription(reminder.triggerAt, now, zone)
    }

    fun repeatText(days: List<Int>): String {
        val valid = days.filter { it in 1..7 }.distinct().sorted()
        return when {
            valid.isEmpty() -> "does not repeat"
            valid.size == 7 -> "every day"
            valid.toSet() == setOf(2, 3, 4, 5, 6) -> "weekdays"
            valid.toSet() == setOf(1, 7) -> "weekends"
            valid.size == 1 -> "every ${dayName(valid.first())}"
            else -> "every " + valid.joinToString(", ") { dayName(it) }
        }
    }

    /** 1=Sunday … 7=Saturday, matching Calendar and the wire schema. */
    private fun dayConstant(date: LocalDate): Int = date.dayOfWeek.value % 7 + 1

    private fun dueDate(reminder: Reminder, zone: ZoneId): LocalDate =
        Instant.ofEpochMilli(reminder.triggerAt).atZone(zone).toLocalDate()

    private fun countdown(reminder: Reminder, now: Long): String {
        val remaining = reminder.triggerAt - now
        if (remaining <= 0L) return "finished"
        val minutes = (remaining + 59_999L) / 60_000L
        return when {
            minutes >= 60 -> "in ${minutes / 60}h ${minutes % 60}m"
            else -> "in ${minutes}m"
        }
    }

    private fun defaultTitle(kind: String): String = when (kind) {
        KIND_TIMER -> "Timer"
        KIND_ALARM -> "Alarm"
        else -> "Reminder"
    }

    private fun clock(hour: Int, minute: Int): String = String.format(Locale.US, "%02d:%02d", hour, minute)

    private fun dayName(day: Int): String = when (day) {
        1 -> "Sun"
        2 -> "Mon"
        3 -> "Tue"
        4 -> "Wed"
        5 -> "Thu"
        6 -> "Fri"
        7 -> "Sat"
        else -> "?"
    }

    private val CLOCK = DateTimeFormatter.ofPattern("HH:mm", Locale.US)
    private val WEEKDAY = DateTimeFormatter.ofPattern("EEE", Locale.US)
    private val MONTH_DAY = DateTimeFormatter.ofPattern("MMM d", Locale.US)
}
