package dev.jude.assistant.automation

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Local-time arithmetic for time triggers. Everything goes through `java.time` and the phone's own
 * zone, so a daily 07:00 keeps its wall-clock meaning across a DST change instead of drifting by an
 * hour. Free of Android so the DST, weekday, and catch-up branches run as JVM tests.
 */
object AutomationSchedule {

    /**
     * How late a missed firing may run. A reboot or a dead battery can skip one occurrence; it runs
     * once when the phone comes back, but an occurrence older than this is dropped instead of
     * arriving hours after the moment it was for.
     */
    const val CATCH_UP_WINDOW_MS = 6 * 60 * 60 * 1000L

    /** The next firing strictly after [from], or null for a one-shot already in the past. */
    fun nextFire(trigger: AutomationTrigger, from: Long, zone: ZoneId): Long? {
        val time = trigger as? AutomationTrigger.Time ?: return null
        return nextFire(time, from, zone)
    }

    fun nextFire(time: AutomationTrigger.Time, from: Long, zone: ZoneId): Long? =
        when (time.repeat) {
            AutomationRepeat.ONCE -> time.at.takeIf { it > from }
            AutomationRepeat.DAILY -> nextClock(time, from, zone) { true }
            AutomationRepeat.WEEKDAYS -> nextClock(time, from, zone) { date ->
                date.dayOfWeek.value in 1..5
            }
            AutomationRepeat.WEEKLY -> {
                val days = time.days.filter { it in 1..7 }.distinct()
                if (days.isEmpty()) {
                    null
                } else {
                    nextClock(time, from, zone) { date -> dayConstant(date) in days }
                }
            }
        }

    /** The most recent firing at or before [now], used to catch up exactly once. */
    fun previousFire(trigger: AutomationTrigger, now: Long, zone: ZoneId): Long? {
        val time = trigger as? AutomationTrigger.Time ?: return null
        if (time.repeat == AutomationRepeat.ONCE) return time.at.takeIf { it <= now }
        if (time.hour !in 0..23 || time.minute !in 0..59) return null
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        for (offset in 0..7) {
            val date = today.minusDays(offset.toLong())
            if (!allowed(time, date)) continue
            val at = ZonedDateTime.of(date, LocalTime.of(time.hour, time.minute), zone)
                .toInstant()
                .toEpochMilli()
            if (at <= now) return at
        }
        return null
    }

    /**
     * The occurrence that was missed and should run once now, or null. A firing counts as missed
     * only when it happened after the automation existed, after its last run, and inside the
     * catch-up window. That makes boot, package replace, and every later reschedule idempotent.
     */
    fun missed(automation: Automation, now: Long, zone: ZoneId): Long? {
        if (!automation.enabled) return null
        val at = previousFire(automation.trigger, now, zone) ?: return null
        if (at <= automation.lastRunAt) return null
        if (at < automation.createdAt) return null
        if (now - at > CATCH_UP_WINDOW_MS) return null
        return at
    }

    /** True when [date] is one the trigger repeats on; a one-shot is handled by its instant. */
    fun allowed(time: AutomationTrigger.Time, date: LocalDate): Boolean = when (time.repeat) {
        AutomationRepeat.ONCE, AutomationRepeat.DAILY -> true
        AutomationRepeat.WEEKDAYS -> date.dayOfWeek.value in 1..5
        AutomationRepeat.WEEKLY -> dayConstant(date) in time.days
    }

    private fun nextClock(
        time: AutomationTrigger.Time,
        from: Long,
        zone: ZoneId,
        allowed: (LocalDate) -> Boolean,
    ): Long? {
        if (time.hour !in 0..23 || time.minute !in 0..59) return null
        val today = Instant.ofEpochMilli(from).atZone(zone).toLocalDate()
        for (offset in 0..7) {
            val date = today.plusDays(offset.toLong())
            if (!allowed(date)) continue
            // An ambiguous fall-back time resolves to the earlier offset; a spring-forward gap
            // moves the wall time to the first instant that exists.
            val at = ZonedDateTime.of(date, LocalTime.of(time.hour, time.minute), zone)
                .toInstant()
                .toEpochMilli()
            if (at > from) return at
        }
        return null
    }

    /** 1=Sunday … 7=Saturday, the same numbering the reminder tools and the wire schema use. */
    fun dayConstant(date: LocalDate): Int = date.dayOfWeek.value % 7 + 1
}
