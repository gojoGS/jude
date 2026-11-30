package dev.jude.assistant

import dev.jude.assistant.reminders.Reminder
import dev.jude.assistant.reminders.ReminderLogic
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReminderLogicTest {

    private val zone: ZoneId = ZoneId.of("UTC")

    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long =
        LocalDateTime.of(year, month, day, hour, minute)
            .toInstant(ZoneOffset.UTC)
            .toEpochMilli()

    private fun task(
        id: Long = 1L,
        triggerAt: Long,
        done: Boolean = false,
        completedAt: Long = 0L,
        label: String = "Call landlord",
        note: String = "",
    ) = Reminder(
        id = id,
        kind = ReminderLogic.KIND_TASK,
        triggerAt = triggerAt,
        label = label,
        note = note,
        done = done,
        completedAt = completedAt,
    )

    @Test
    fun `a task due later today is its own next occurrence`() {
        val due = at(2026, 11, 26, 17, 0)
        val now = at(2026, 11, 26, 12, 0)

        assertEquals(due, ReminderLogic.nextOccurrence(task(triggerAt = due), now, zone))
    }

    @Test
    fun `a done task has no next occurrence`() {
        val due = at(2026, 11, 26, 17, 0)
        val done = task(triggerAt = due, done = true, completedAt = at(2026, 11, 26, 13, 0))

        assertNull(ReminderLogic.nextOccurrence(done, at(2026, 11, 26, 12, 0), zone))
    }

    @Test
    fun `a repeating alarm advances to today and then the next matching day`() {
        // 23 November 2026 is a Monday; 2 is the Calendar Monday constant.
        val reminder = Reminder(
            id = 5L,
            kind = ReminderLogic.KIND_ALARM,
            triggerAt = at(2026, 11, 23, 7, 0),
            label = "Wake up",
            days = listOf(2),
            hour = 7,
            minute = 0,
        )

        assertEquals(
            at(2026, 11, 23, 7, 0),
            ReminderLogic.nextOccurrence(reminder, at(2026, 11, 23, 6, 0), zone),
        )
        // Exactly at the firing time is already past, so the series moves a week ahead.
        assertEquals(
            at(2026, 11, 30, 7, 0),
            ReminderLogic.nextOccurrence(reminder, at(2026, 11, 23, 7, 0), zone),
        )
    }

    @Test
    fun `a repeating reminder rolls forward after firing and keeps the series`() {
        val reminder = Reminder(
            id = 5L,
            kind = ReminderLogic.KIND_ALARM,
            triggerAt = at(2026, 11, 23, 7, 0),
            label = "Wake up",
            days = listOf(2),
            hour = 7,
            minute = 0,
        )
        val firedAt = at(2026, 11, 23, 7, 0)

        val after = ReminderLogic.afterFiring(reminder, firedAt, zone)

        assertEquals(at(2026, 11, 30, 7, 0), after?.triggerAt)
        assertEquals(firedAt, after?.lastFiredAt)
        assertFalse(after?.done ?: true)
        assertEquals(listOf(2), after?.days)
    }

    @Test
    fun `a fired one-shot stays stored for Done instead of disappearing`() {
        val due = at(2026, 11, 26, 17, 0)

        val after = ReminderLogic.afterFiring(task(triggerAt = due), due, zone)

        assertEquals(due, after?.triggerAt)
        assertEquals(due, after?.lastFiredAt)
        assertFalse(after?.done ?: true)
    }

    @Test
    fun `snooze moves the trigger ten minutes and keeps the repeat fields`() {
        val reminder = Reminder(
            id = 5L,
            kind = ReminderLogic.KIND_ALARM,
            triggerAt = at(2026, 11, 23, 7, 0),
            label = "Wake up",
            days = listOf(2),
            hour = 7,
            minute = 0,
        )
        val now = at(2026, 11, 23, 6, 0)

        val snoozed = ReminderLogic.snooze(reminder, now, 10)

        assertEquals(now + 600_000L, snoozed.triggerAt)
        assertEquals(listOf(2), snoozed.days)
        assertEquals(7, snoozed.hour)
    }

    @Test
    fun `notification Done completes a one-shot but only skips a repeating firing`() {
        val now = at(2026, 11, 26, 17, 10)
        val oneShot = ReminderLogic.notificationDone(task(triggerAt = at(2026, 11, 26, 17, 0)), now)
        assertTrue(oneShot.done)
        assertEquals(now, oneShot.completedAt)

        val repeating = Reminder(
            id = 5L,
            kind = ReminderLogic.KIND_ALARM,
            triggerAt = at(2026, 11, 30, 7, 0),
            label = "Wake up",
            days = listOf(2),
            hour = 7,
            minute = 0,
        )
        val skipped = ReminderLogic.notificationDone(repeating, now)

        assertFalse(skipped.done)
        assertEquals(repeating.triggerAt, skipped.triggerAt)
        assertEquals(0L, skipped.completedAt)
        assertEquals(now, skipped.lastFiredAt)
    }

    @Test
    fun `explicit done marks and clears completion`() {
        val reminder = task(triggerAt = at(2026, 11, 26, 17, 0))

        val done = ReminderLogic.markDone(reminder, true, 1_000L)
        assertTrue(done.done)
        assertEquals(1_000L, done.completedAt)

        val reopened = ReminderLogic.markDone(done, false, 2_000L)
        assertFalse(reopened.done)
        assertEquals(0L, reopened.completedAt)
        assertEquals(0L, reopened.lastFiredAt)
    }

    @Test
    fun `next schedule skips fired and done reminders but keeps a snoozed one`() {
        val now = at(2026, 11, 26, 12, 0)
        val fired = task(triggerAt = at(2026, 11, 26, 11, 0)).copy(lastFiredAt = at(2026, 11, 26, 11, 0))
        assertNull(ReminderLogic.nextSchedule(fired, now, zone))

        val snoozed = fired.copy(triggerAt = at(2026, 11, 26, 12, 10))
        assertEquals(snoozed.triggerAt, ReminderLogic.nextSchedule(snoozed, now, zone))

        val done = task(triggerAt = at(2026, 11, 26, 17, 0), done = true)
        assertNull(ReminderLogic.nextSchedule(done, now, zone))

        // A missed one-shot with no fire record runs shortly after boot.
        val missed = task(triggerAt = at(2026, 11, 26, 9, 0))
        assertEquals(now + 2_000L, ReminderLogic.nextSchedule(missed, now, zone))
    }

    @Test
    fun `grouping separates today upcoming overdue and done`() {
        val now = at(2026, 11, 26, 12, 0)
        val reminders = listOf(
            task(id = 1L, triggerAt = at(2026, 11, 26, 17, 0), label = "Today"),
            task(id = 2L, triggerAt = at(2026, 11, 27, 9, 0), label = "Tomorrow"),
            task(id = 3L, triggerAt = at(2026, 11, 26, 9, 0), label = "Late"),
            task(
                id = 4L,
                triggerAt = at(2026, 11, 25, 9, 0),
                done = true,
                completedAt = at(2026, 11, 25, 10, 0),
                label = "Finished",
            ),
        )

        val grouped = ReminderLogic.group(reminders, now, zone)

        assertEquals(listOf(1L), grouped.today.map { it.id })
        assertEquals(listOf(2L), grouped.upcoming.map { it.id })
        assertEquals(listOf(3L), grouped.overdue.map { it.id })
        assertEquals(listOf(4L), grouped.done.map { it.id })
        assertEquals(listOf(1L, 2L, 3L, 4L), grouped.all().map { it.id })
    }

    @Test
    fun `grouping sorts open items by time and done items newest first`() {
        val now = at(2026, 11, 26, 12, 0)
        val reminders = listOf(
            task(id = 1L, triggerAt = at(2026, 11, 26, 19, 0)),
            task(id = 2L, triggerAt = at(2026, 11, 26, 15, 0)),
            task(id = 3L, triggerAt = at(2026, 11, 26, 10, 0)),
            task(id = 4L, triggerAt = at(2026, 11, 25, 10, 0), done = true, completedAt = 100L),
            task(id = 5L, triggerAt = at(2026, 11, 24, 10, 0), done = true, completedAt = 200L),
        )

        val grouped = ReminderLogic.group(reminders, now, zone)

        assertEquals(listOf(2L, 1L), grouped.today.map { it.id })
        assertEquals(listOf(3L), grouped.overdue.map { it.id })
        assertEquals(listOf(5L, 4L), grouped.done.map { it.id })
    }

    @Test
    fun `a repeating alarm shows as upcoming on its next day`() {
        val now = at(2026, 11, 26, 12, 0)
        val alarm = Reminder(
            id = 6L,
            kind = ReminderLogic.KIND_ALARM,
            triggerAt = at(2026, 11, 30, 7, 0),
            label = "Wake up",
            days = listOf(2),
            hour = 7,
            minute = 0,
        )

        val grouped = ReminderLogic.group(listOf(alarm), now, zone)

        assertEquals(listOf(6L), grouped.upcoming.map { it.id })
        assertTrue(grouped.today.isEmpty())
        assertTrue(grouped.overdue.isEmpty())
    }

    @Test
    fun `summary is short and reads naturally`() {
        val now = at(2026, 11, 26, 12, 0)
        val task = task(triggerAt = at(2026, 11, 26, 17, 0))
        assertEquals("Call landlord · today 17:00", ReminderLogic.summary(task, now, zone))

        val repeating = Reminder(
            id = 5L,
            kind = ReminderLogic.KIND_ALARM,
            triggerAt = at(2026, 11, 30, 7, 0),
            label = "Wake up",
            days = listOf(2),
            hour = 7,
            minute = 0,
        )
        assertEquals("Wake up · every Mon at 07:00", ReminderLogic.summary(repeating, now, zone))

        val done = task(triggerAt = at(2026, 11, 26, 17, 0), done = true)
        assertEquals("Call landlord · done", ReminderLogic.summary(done, now, zone))
    }

    @Test
    fun `repeat text covers daily weekdays weekends and single days`() {
        assertEquals("does not repeat", ReminderLogic.repeatText(emptyList()))
        assertEquals("every day", ReminderLogic.repeatText((1..7).toList()))
        assertEquals("weekdays", ReminderLogic.repeatText(listOf(2, 3, 4, 5, 6)))
        assertEquals("weekends", ReminderLogic.repeatText(listOf(1, 7)))
        assertEquals("every Thu", ReminderLogic.repeatText(listOf(5)))
    }

    @Test
    fun `due times accept an offset or relative minutes and reject neither`() {
        assertEquals(
            at(2026, 11, 26, 16, 0),
            ReminderLogic.parseDueAt("2026-11-26T17:00:00+01:00", null, now = 1L).getOrThrow(),
        )
        assertEquals(
            1_000L + 30 * 60_000L,
            ReminderLogic.parseDueAt("", 30, now = 1_000L).getOrThrow(),
        )
        assertTrue(ReminderLogic.parseDueAt("", null, 1_000L).isFailure)
        assertTrue(ReminderLogic.parseDueAt("tomorrow", null, 1_000L).isFailure)
        assertTrue(ReminderLogic.parseDueAt("", 0, 1_000L).isFailure)
        assertTrue(
            ReminderLogic.parseDueAt("", ReminderLogic.MAX_IN_MINUTES + 1, 1_000L).isFailure,
        )
    }

    @Test
    fun `tool arguments are normalized and limited`() {
        assertEquals("Call landlord", ReminderLogic.normalizeText("  Call landlord "))
        assertNull(ReminderLogic.normalizeText("   "))
        assertNull(ReminderLogic.normalizeText("x".repeat(ReminderLogic.MAX_TEXT + 1)))

        assertEquals("task", ReminderLogic.normalizeKind(""))
        assertEquals("alarm", ReminderLogic.normalizeKind(" Alarm "))
        assertNull(ReminderLogic.normalizeKind("meeting"))

        assertEquals(listOf(2, 5), ReminderLogic.normalizeDays(listOf(2, 5, 2)))
        assertNull(ReminderLogic.normalizeDays(listOf(0)))
        assertNull(ReminderLogic.normalizeDays(listOf(8)))
    }
}
