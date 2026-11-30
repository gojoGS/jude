package dev.jude.assistant

import dev.jude.assistant.briefing.Briefing
import dev.jude.assistant.platform.WidgetNext
import dev.jude.assistant.reminders.Reminder
import dev.jude.assistant.reminders.ReminderLogic
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Which item the widget names next, across the reminder store and the briefing store. Uses a
 * fixed instant so "today"/"tomorrow" wording and weekday rollovers are pinned.
 */
class WidgetNextTest {

    private val zone: ZoneId = ZoneId.of("UTC")

    private fun at(month: Int, day: Int, hour: Int, minute: Int): Long =
        ZonedDateTime.of(2026, month, day, hour, minute, 0, 0, zone)
            .toInstant()
            .toEpochMilli()

    private fun reminder(at: Long, label: String = "Call landlord", days: List<Int> = emptyList()): Reminder =
        Reminder(
            id = 1L,
            kind = "task",
            triggerAt = at,
            label = label,
            days = days,
            hour = if (days.isEmpty()) -1 else 7,
            minute = if (days.isEmpty()) -1 else 0,
        )

    private fun briefing(hour: Int, minute: Int, days: List<Int> = (1..7).toList(), enabled: Boolean = true) =
        Briefing(
            id = 2L,
            name = "Morning",
            prompt = "Brief me",
            hour = hour,
            minute = minute,
            days = days,
            enabled = enabled,
        )

    @Test
    fun `the sooner reminder wins and keeps its label and local time`() {
        // Sunday 29 November 2026, 10:00.
        val now = at(11, 29, 10, 0)
        val summary = WidgetNext.build(
            reminders = listOf(reminder(at(11, 29, 12, 30))),
            briefings = listOf(briefing(hour = 18, minute = 0)),
            briefingsEnabled = true,
            now = now,
            zone = zone,
        )

        assertEquals(WidgetNext.Kind.REMINDER, summary.next?.kind)
        assertEquals("Call landlord", summary.next?.title)
        assertEquals("today 12:30", summary.next?.time)
        assertEquals("today 18:00", summary.briefing?.time)
    }

    @Test
    fun `a sooner briefing wins while the reminder stays visible`() {
        val now = at(11, 29, 10, 0)
        val summary = WidgetNext.build(
            reminders = listOf(reminder(at(11, 29, 20, 0))),
            briefings = listOf(briefing(hour = 18, minute = 0)),
            briefingsEnabled = true,
            now = now,
            zone = zone,
        )

        assertEquals(WidgetNext.Kind.BRIEFING, summary.next?.kind)
        assertEquals("today 18:00", summary.next?.time)
        assertEquals("today 20:00", summary.reminder?.time)
    }

    @Test
    fun `nothing scheduled means no reminder and briefings off`() {
        val summary = WidgetNext.build(
            reminders = emptyList(),
            briefings = listOf(briefing(hour = 7, minute = 0)),
            briefingsEnabled = false,
            now = at(11, 29, 10, 0),
            zone = zone,
        )

        assertNull(summary.next)
        assertNull(summary.reminder)
        assertNull(summary.briefing)
    }

    @Test
    fun `a done reminder and an empty-day briefing are both skipped`() {
        val now = at(11, 29, 10, 0)
        val done = reminder(at(11, 29, 12, 0)).copy(done = true)
        val summary = WidgetNext.build(
            reminders = listOf(done),
            briefings = listOf(briefing(hour = 7, minute = 0, days = emptyList())),
            briefingsEnabled = true,
            now = now,
            zone = zone,
        )

        assertNull(summary.next)
        assertNull(summary.reminder)
        assertNull(summary.briefing)
    }

    @Test
    fun `a weekday repeat rolls from Friday morning to Monday`() {
        // Friday 4 December 2026, after the 07:00 firing. 2..6 are Mon..Fri in the reminder store.
        val now = at(12, 4, 8, 0)
        val summary = WidgetNext.build(
            reminders = listOf(
                reminder(at = now, label = "Standup", days = listOf(2, 3, 4, 5, 6)),
            ),
            briefings = emptyList(),
            briefingsEnabled = false,
            now = now,
            zone = zone,
        )

        assertEquals("Mon 07:00", summary.reminder?.time)
        assertEquals(WidgetNext.Kind.REMINDER, summary.next?.kind)
    }

    @Test
    fun `an every-day briefing that already fired today moves to tomorrow`() {
        val summary = WidgetNext.build(
            reminders = emptyList(),
            briefings = listOf(briefing(hour = 7, minute = 0)),
            briefingsEnabled = true,
            now = at(11, 29, 8, 0),
            zone = zone,
        )

        assertEquals("tomorrow 07:00", summary.briefing?.time)
        assertEquals(WidgetNext.Kind.BRIEFING, summary.next?.kind)
    }

    @Test
    fun `an overnight briefing is sooner than a morning reminder`() {
        // 23:50 on Sunday; the next briefing is 00:30 tomorrow, the reminder is 08:00 tomorrow.
        val now = at(11, 29, 23, 50)
        val summary = WidgetNext.build(
            reminders = listOf(reminder(at(11, 30, 8, 0))),
            briefings = listOf(briefing(hour = 0, minute = 30)),
            briefingsEnabled = true,
            now = now,
            zone = zone,
        )

        assertEquals(WidgetNext.Kind.BRIEFING, summary.next?.kind)
        assertEquals("tomorrow 00:30", summary.next?.time)
        assertEquals("tomorrow 08:00", summary.reminder?.time)
    }

    @Test
    fun `an empty label falls back to the kind's name`() {
        val now = at(11, 29, 10, 0)
        val summary = WidgetNext.build(
            reminders = listOf(
                Reminder(
                    id = 9L,
                    kind = ReminderLogic.KIND_ALARM,
                    triggerAt = at(11, 29, 11, 0),
                    label = " ",
                ),
            ),
            briefings = emptyList(),
            briefingsEnabled = false,
            now = now,
            zone = zone,
        )

        assertEquals("Alarm", summary.next?.title)
    }
}
