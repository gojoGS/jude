package dev.jude.assistant

import dev.jude.assistant.automation.Automation
import dev.jude.assistant.automation.AutomationRepeat
import dev.jude.assistant.automation.AutomationSchedule
import dev.jude.assistant.automation.AutomationTrigger
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Time-trigger arithmetic, including both DST boundaries. The engine must keep a daily 07:00 at
 * 07:00 local, not drift by an hour, and a missed occurrence must produce one catch-up, not a burst.
 */
class AutomationScheduleTest {

    private val zone: ZoneId = ZoneId.of("Europe/Budapest")

    private fun at(date: String, time: String): Long =
        ZonedDateTime.of(LocalDate.parse(date), LocalTime.parse(time), zone)
            .toInstant()
            .toEpochMilli()

    private fun daily(hour: Int = 7, minute: Int = 0) =
        AutomationTrigger.Time(AutomationRepeat.DAILY, hour = hour, minute = minute)

    @Test
    fun `a one-shot fires only while its instant is ahead`() {
        val future = at("2026-11-30", "07:00")
        val trigger = AutomationTrigger.Time(AutomationRepeat.ONCE, at = future)

        assertEquals(future, AutomationSchedule.nextFire(trigger, future - 1, zone))
        assertNull(AutomationSchedule.nextFire(trigger, future, zone))
        assertNull(AutomationSchedule.nextFire(trigger, future + 1, zone))
    }

    @Test
    fun `daily is today when the clock time is still ahead and tomorrow after it`() {
        val trigger = daily()

        assertEquals(at("2026-11-29", "07:00"), AutomationSchedule.nextFire(trigger, at("2026-11-29", "06:00"), zone))
        assertEquals(at("2026-11-30", "07:00"), AutomationSchedule.nextFire(trigger, at("2026-11-29", "07:00"), zone))
        assertEquals(at("2026-11-30", "07:00"), AutomationSchedule.nextFire(trigger, at("2026-11-29", "20:00"), zone))
        assertEquals(at("2026-11-30", "07:00"), AutomationSchedule.nextFire(trigger, at("2026-11-29", "08:00"), zone))
    }

    @Test
    fun `weekdays skip the weekend`() {
        val trigger = AutomationTrigger.Time(AutomationRepeat.WEEKDAYS, hour = 7, minute = 0)
        // 2026-11-28 is a Saturday.
        assertEquals(
            at("2026-11-30", "07:00"),
            AutomationSchedule.nextFire(trigger, at("2026-11-28", "08:00"), zone),
        )
    }

    @Test
    fun `weekly uses the selected day numbers`() {
        // 1=Sunday … 7=Saturday; pick Wednesday.
        val trigger = AutomationTrigger.Time(
            AutomationRepeat.WEEKLY,
            hour = 9,
            minute = 30,
            days = listOf(4),
        )
        // 2026-11-29 is a Sunday.
        val next = AutomationSchedule.nextFire(trigger, at("2026-11-29", "12:00"), zone)
        assertEquals(at("2026-12-02", "09:30"), next)
    }

    @Test
    fun `daily across the spring-forward gap moves to the first existing instant`() {
        // Budapest skips 02:00–03:00 on 2026-03-29.
        val trigger = daily(hour = 2, minute = 30)
        val next = AutomationSchedule.nextFire(trigger, at("2026-03-28", "12:00"), zone)

        val local = java.time.Instant.ofEpochMilli(next!!).atZone(zone)
        assertEquals(LocalTime.of(3, 30), local.toLocalTime())
        assertEquals(LocalDate.of(2026, 3, 29), local.toLocalDate())
    }

    @Test
    fun `daily across the fall-back overlap keeps the earlier offset`() {
        // Budapest 02:30 happens twice on 2026-10-25; the earlier (+02:00) is the chosen one.
        val trigger = daily(hour = 2, minute = 30)
        val next = AutomationSchedule.nextFire(trigger, at("2026-10-24", "12:00"), zone)

        val local = java.time.Instant.ofEpochMilli(next!!).atZone(zone)
        assertEquals(LocalTime.of(2, 30), local.toLocalTime())
        assertEquals(ZoneOffset.ofHours(2), local.offset)
    }

    @Test
    fun `previous fire is the most recent occurrence at or before now`() {
        val trigger = daily()

        assertEquals(
            at("2026-11-29", "07:00"),
            AutomationSchedule.previousFire(trigger, at("2026-11-29", "08:00"), zone),
        )
        assertEquals(
            at("2026-11-28", "07:00"),
            AutomationSchedule.previousFire(trigger, at("2026-11-29", "06:00"), zone),
        )
    }

    @Test
    fun `a missed recurring firing runs once inside the catch-up window`() {
        val created = at("2026-11-28", "09:00")
        val automation = Automation(
            id = 1L,
            title = "Morning",
            trigger = daily(),
            createdAt = created,
        )

        assertEquals(
            at("2026-11-29", "07:00"),
            AutomationSchedule.missed(automation, at("2026-11-29", "09:00"), zone),
        )
        assertNull(AutomationSchedule.missed(automation, at("2026-11-29", "14:00"), zone))
    }

    @Test
    fun `a firing that already ran or predates the automation is not missed`() {
        val created = at("2026-11-28", "09:00")
        val ran = Automation(
            id = 1L,
            title = "Morning",
            trigger = daily(),
            lastRunAt = at("2026-11-29", "07:00"),
            createdAt = created,
        )
        val future = Automation(
            id = 2L,
            title = "Later",
            trigger = daily(),
            createdAt = at("2026-11-29", "08:00"),
        )

        assertNull(AutomationSchedule.missed(ran, at("2026-11-29", "09:00"), zone))
        assertNull(AutomationSchedule.missed(future, at("2026-11-29", "09:00"), zone))
    }

    @Test
    fun `a missed one-shot still runs once inside the window`() {
        val automation = Automation(
            id = 3L,
            title = "Once",
            trigger = AutomationTrigger.Time(AutomationRepeat.ONCE, at = at("2026-11-29", "07:00")),
            createdAt = at("2026-11-28", "09:00"),
        )

        assertEquals(
            at("2026-11-29", "07:00"),
            AutomationSchedule.missed(automation, at("2026-11-29", "09:00"), zone),
        )
        assertNull(AutomationSchedule.missed(automation, at("2026-11-29", "20:00"), zone))
    }
}
