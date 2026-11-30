package dev.jude.assistant

import dev.jude.assistant.automation.AutomationCalendar
import dev.jude.assistant.automation.AutomationText
import dev.jude.assistant.automation.AutomationTrigger
import dev.jude.assistant.automation.CalendarAutomationEvent
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Calendar trigger arithmetic: which event wins, when its alarm is due, and whether a delivered
 * alarm still has an event. Every case works on plain millis, so no provider is involved.
 */
class AutomationCalendarTest {

    private val now = 1_800_000_000_000L
    private val minute = 60_000L
    private val trigger = AutomationTrigger.CalendarEvent(leadMinutes = 10, text = "dent")

    private fun event(
        begin: Long,
        title: String = "Dentist",
        allDay: Boolean = false,
        canceled: Boolean = false,
    ) = CalendarAutomationEvent(
        begin = begin,
        end = begin + 30 * minute,
        allDay = allDay,
        title = title,
        canceled = canceled,
    )

    @Test
    fun `the earliest matching event decides the alarm instant`() {
        val events = listOf(
            event(now + 50 * minute, "Lunch"),
            event(now + 5 * minute, "Dinner"),
            event(now + 30 * minute, "Dentist checkup"),
        )

        assertEquals(now + 20 * minute, AutomationCalendar.nextFire(trigger, events, now))
    }

    @Test
    fun `all-day, canceled, and already started events are skipped`() {
        val events = listOf(
            event(now + 5 * minute, "Dentist", allDay = true),
            event(now + 6 * minute, "Dentist", canceled = true),
            event(now - 5 * minute, "Dentist"),
            event(now + 45 * minute, "Dentist"),
        )

        assertEquals(now + 35 * minute, AutomationCalendar.nextFire(trigger, events, now))
    }

    @Test
    fun `a window more than a minute in the past skips to the next matching event`() {
        val events = listOf(
            event(now + 8 * minute, "Dentist"),
            event(now + 50 * minute, "Dentist"),
        )

        assertEquals(now + 40 * minute, AutomationCalendar.nextFire(trigger, events, now))
    }

    @Test
    fun `a window less than a minute in the past still arms, which fires at once`() {
        val begin = now + 10 * minute + 30_000L
        val events = listOf(event(begin, "Dentist"))

        assertEquals(begin - 10 * minute, AutomationCalendar.nextFire(trigger, events, now))
    }

    @Test
    fun `the firing path arms the event after the one just announced`() {
        val events = listOf(
            event(now + 10 * minute, "Dentist"),
            event(now + 40 * minute, "Dentist"),
        )

        assertEquals(
            now + 30 * minute,
            AutomationCalendar.nextFire(trigger, events, now + 1_000L, graceMs = 0),
        )
    }

    @Test
    fun `no matching event means no alarm`() {
        val events = listOf(event(now + 5 * minute, "Lunch"))

        assertNull(AutomationCalendar.nextFire(trigger, events, now))
        assertNull(AutomationCalendar.nextFire(trigger, emptyList(), now))
    }

    @Test
    fun `a delivered alarm is due for the event it was armed for`() {
        val due = event(now + 10 * minute, "Dentist")
        val events = listOf(event(now + 2 * minute, "Lunch"), due)

        assertEquals(due, AutomationCalendar.dueEvent(trigger, events, now))
    }

    @Test
    fun `a delivered alarm with no matching event does not fire`() {
        val events = listOf(
            event(now + 10 * minute, "Dentist", canceled = true),
            event(now - 2 * minute, "Dentist"),
        )

        assertNull(AutomationCalendar.dueEvent(trigger, events, now))
    }

    @Test
    fun `the row summary names the filter or says the next event`() {
        assertEquals(
            "10 min before \"Dentist\"",
            AutomationText.trigger(
                AutomationTrigger.CalendarEvent(10, "Dentist"),
                now,
                ZoneId.of("UTC"),
            ),
        )
        assertEquals(
            "5 min before your next event",
            AutomationText.trigger(AutomationTrigger.CalendarEvent(5), now, ZoneId.of("UTC")),
        )
    }
}
