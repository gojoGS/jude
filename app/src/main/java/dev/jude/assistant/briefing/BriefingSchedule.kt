package dev.jude.assistant.briefing

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * Local-time firing math for briefings.
 *
 * All arithmetic is `java.time` based: a briefing keeps its wall-clock time across a DST change,
 * unlike adding 24 hours to the previous firing. Pure Kotlin on purpose, so the weekdays, quiet
 * hours, and DST cases stay unit-testable without Android.
 */
object BriefingSchedule {

    /**
     * The first firing strictly after [from] on one of [days] (ISO 1 = Monday … 7 = Sunday).
     * A local time that does not exist because of a spring-forward gap moves to the first instant
     * that does; an ambiguous fall-back time resolves to the earlier offset. Null means no days.
     */
    fun nextFire(hour: Int, minute: Int, days: Set<Int>, from: Long, zone: ZoneId): Long? {
        if (days.isEmpty()) return null
        val start = Instant.ofEpochMilli(from).atZone(zone)
        for (offset in 0..7) {
            val date = start.toLocalDate().plusDays(offset.toLong())
            if (date.dayOfWeek.value !in days) continue
            val candidate = ZonedDateTime.of(date, LocalTime.of(hour, minute), zone)
            val at = candidate.toInstant().toEpochMilli()
            if (at > from) return at
        }
        return null
    }

    fun minuteOfDay(at: Long, zone: ZoneId): Int =
        Instant.ofEpochMilli(at).atZone(zone).toLocalTime().let { it.hour * 60 + it.minute }

    /** Half-open window `[start, end)`; a window that wraps midnight is handled. Equal = disabled. */
    fun inQuietHours(minuteOfDay: Int, start: Int, end: Int): Boolean {
        if (start == end) return false
        return if (start < end) {
            minuteOfDay >= start && minuteOfDay < end
        } else {
            minuteOfDay >= start || minuteOfDay < end
        }
    }

    /**
     * The next instant the quiet window ends, used to deliver a briefing that would otherwise fire
     * inside it. Only meaningful while the window is active; afterwards it returns a future end.
     */
    fun quietHoursEnd(at: Long, start: Int, end: Int, zone: ZoneId): Long {
        val now = Instant.ofEpochMilli(at).atZone(zone)
        val endTime = LocalTime.of((end / 60) % 24, end % 60)
        var candidate = ZonedDateTime.of(now.toLocalDate(), endTime, zone)
        if (!candidate.toInstant().isAfter(now.toInstant())) {
            candidate = ZonedDateTime.of(now.toLocalDate().plusDays(1), endTime, zone)
        }
        return candidate.toInstant().toEpochMilli()
    }
}
