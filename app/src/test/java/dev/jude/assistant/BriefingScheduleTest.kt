package dev.jude.assistant

import dev.jude.assistant.briefing.BriefingSchedule
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BriefingScheduleTest {

    private val zone = ZoneId.of("Europe/Budapest")

    private fun at(text: String): Long = OffsetDateTime.parse(text).toInstant().toEpochMilli()

    private fun local(at: Long): String = Instant.ofEpochMilli(at).atZone(zone).toOffsetDateTime().toString()

    private fun next(
        hour: Int,
        minute: Int,
        days: Set<Int>,
        from: String,
    ): Long? = BriefingSchedule.nextFire(hour, minute, days, at(from), zone)

    @Test
    fun `a time still ahead fires today`() {
        assertEquals(
            "2026-08-10T07:00+02:00",
            local(next(7, 0, (1..5).toSet(), "2026-08-10T06:00:00+02:00")!!),
        )
    }

    @Test
    fun `a time already past moves to the next selected weekday`() {
        assertEquals(
            "2026-08-11T07:00+02:00",
            local(next(7, 0, (1..5).toSet(), "2026-08-10T08:00:00+02:00")!!),
        )
    }

    @Test
    fun `weekends are skipped when only weekdays are selected`() {
        assertEquals(
            "2026-08-17T07:00+02:00",
            local(next(7, 0, (1..5).toSet(), "2026-08-14T09:00:00+02:00")!!),
        )
    }

    @Test
    fun `a single day fires once a week`() {
        assertEquals(
            "2026-08-17T07:00+02:00",
            local(next(7, 0, setOf(1), "2026-08-12T12:00:00+02:00")!!),
        )
    }

    @Test
    fun `firing exactly at the scheduled instant moves to the next occurrence`() {
        assertEquals(
            "2026-08-17T07:00+02:00",
            local(next(7, 0, setOf(1), "2026-08-10T07:00:00+02:00")!!),
        )
    }

    @Test
    fun `no selected days means no next fire`() {
        assertNull(next(7, 0, emptySet(), "2026-08-10T06:00:00+02:00"))
    }

    @Test
    fun `a spring forward gap moves to the first existing local time`() {
        // Budapest jumps 02:00 -> 03:00 on 2026-03-29.
        val result = local(next(2, 30, setOf(7), "2026-03-28T12:00:00+01:00")!!)

        assertEquals("2026-03-29T03:30+02:00", result)
    }

    @Test
    fun `a fall back overlap keeps one local time at the earlier offset`() {
        // Budapest repeats 02:00 - 03:00 on 2026-10-25.
        val result = local(next(2, 30, setOf(7), "2026-10-24T12:00:00+02:00")!!)

        assertEquals("2026-10-25T02:30+02:00", result)
    }

    @Test
    fun `the next fire is strictly after the given instant`() {
        val from = at("2026-08-10T07:00:00+02:00")

        assertTrue(BriefingSchedule.nextFire(7, 0, setOf(1), from, zone)!! > from)
    }

    @Test
    fun `quiet hours wrap midnight and are half open`() {
        val start = 22 * 60
        val end = 7 * 60

        assertTrue(BriefingSchedule.inQuietHours(22 * 60, start, end))
        assertTrue(BriefingSchedule.inQuietHours(23 * 60 + 30, start, end))
        assertTrue(BriefingSchedule.inQuietHours(0, start, end))
        assertTrue(BriefingSchedule.inQuietHours(6 * 60 + 59, start, end))
        assertFalse(BriefingSchedule.inQuietHours(7 * 60, start, end))
        assertFalse(BriefingSchedule.inQuietHours(21 * 60 + 59, start, end))
    }

    @Test
    fun `a same day quiet window is half open`() {
        val start = 9 * 60
        val end = 17 * 60

        assertFalse(BriefingSchedule.inQuietHours(8 * 60 + 59, start, end))
        assertTrue(BriefingSchedule.inQuietHours(9 * 60, start, end))
        assertTrue(BriefingSchedule.inQuietHours(16 * 60 + 59, start, end))
        assertFalse(BriefingSchedule.inQuietHours(17 * 60, start, end))
    }

    @Test
    fun `equal quiet bounds disable the window`() {
        assertFalse(BriefingSchedule.inQuietHours(7 * 60, 7 * 60, 7 * 60))
    }

    @Test
    fun `the quiet window end is later today for the morning part`() {
        assertEquals(
            "2026-08-10T07:00+02:00",
            local(
                BriefingSchedule.quietHoursEnd(
                    at("2026-08-10T06:00:00+02:00"),
                    22 * 60,
                    7 * 60,
                    zone,
                ),
            ),
        )
    }

    @Test
    fun `the quiet window end is tomorrow for the evening part`() {
        assertEquals(
            "2026-08-11T07:00+02:00",
            local(
                BriefingSchedule.quietHoursEnd(
                    at("2026-08-10T23:30:00+02:00"),
                    22 * 60,
                    7 * 60,
                    zone,
                ),
            ),
        )
    }
}
