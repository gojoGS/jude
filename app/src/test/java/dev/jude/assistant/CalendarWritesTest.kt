package dev.jude.assistant

import dev.jude.assistant.calendar.CalendarEventSnapshot
import dev.jude.assistant.calendar.CalendarOption
import dev.jude.assistant.calendar.CalendarWrites
import dev.jude.contracts.CreateEventArgs
import dev.jude.contracts.UpdateEventArgs
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test


class CalendarWritesTest {

    private val zone = ZoneId.of("Europe/Budapest")

    private fun at(text: String): Long = OffsetDateTime.parse(text).toInstant().toEpochMilli()

    private fun utcMidnight(text: String): Long = Instant.parse(text).toEpochMilli()

    private fun create(args: CreateEventArgs): CalendarWrites.DraftResult =
        CalendarWrites.create(args, zone)

    private fun draft(args: CreateEventArgs): CalendarWrites.Draft {
        val result = create(args)
        assertTrue("expected a valid draft, got $result", result is CalendarWrites.DraftResult.Ok)
        return (result as CalendarWrites.DraftResult.Ok).draft
    }

    private fun createError(args: CreateEventArgs): String {
        val result = create(args)
        assertTrue("expected an invalid draft, got $result", result is CalendarWrites.DraftResult.Invalid)
        return (result as CalendarWrites.DraftResult.Invalid).message
    }

    private fun snapshot(
        begin: Long = at("2026-02-01T09:00:00+01:00"),
        end: Long = at("2026-02-01T10:00:00+01:00"),
        allDay: Boolean = false,
        title: String = "Standup",
        recurring: Boolean = false,
        deletedAt: Long = 0L,
    ) = CalendarEventSnapshot(
        eventId = 7L,
        calendarId = 3L,
        title = title,
        begin = begin,
        end = end,
        allDay = allDay,
        location = "Office",
        description = "Sprint board",
        timezone = zone.id,
        recurring = recurring,
        deletedAt = deletedAt,
    )

    private fun updateError(args: UpdateEventArgs, current: CalendarEventSnapshot): String {
        val result = CalendarWrites.update(args, current, zone)
        assertTrue("expected an invalid update, got $result", result is CalendarWrites.UpdateResult.Invalid)
        return (result as CalendarWrites.UpdateResult.Invalid).message
    }

    // ------------------------------------------------------------------ create

    @Test
    fun `create needs a title and a readable start`() {
        assertTrue(
            createError(CreateEventArgs(title = " ", start = "2026-02-01T09:00:00+01:00"))
                .contains("needs a title"),
        )
        assertTrue(
            createError(CreateEventArgs(title = "Vet", start = ""))
                .contains("needs a start"),
        )
        assertTrue(
            createError(CreateEventArgs(title = "Vet", start = "tomorrow"))
                .contains("Could not read start"),
        )
    }

    @Test
    fun `create defaults a timed event to one hour`() {
        val draft = draft(
            CreateEventArgs(title = " Vet ", start = "2026-02-01T09:00:00+01:00"),
        )

        assertEquals("Vet", draft.title)
        assertEquals(at("2026-02-01T09:00:00+01:00"), draft.begin)
        assertEquals(
            at("2026-02-01T10:00:00+01:00"),
            draft.end,
        )
        assertFalse(draft.allDay)
        assertEquals(null, draft.calendarId)
    }

    @Test
    fun `create takes an explicit end or a duration but not both`() {
        val withEnd = draft(
            CreateEventArgs(
                title = "Vet",
                start = "2026-02-01T09:00:00+01:00",
                end = "2026-02-01T09:30:00+01:00",
            ),
        )
        assertEquals(at("2026-02-01T09:30:00+01:00"), withEnd.end)

        val withDuration = draft(
            CreateEventArgs(
                title = "Vet",
                start = "2026-02-01T09:00:00+01:00",
                durationMinutes = 45,
            ),
        )
        assertEquals(at("2026-02-01T09:45:00+01:00"), withDuration.end)

        assertEquals(
            "Give end or durationMinutes, not both.",
            createError(
                CreateEventArgs(
                    title = "Vet",
                    start = "2026-02-01T09:00:00+01:00",
                    end = "2026-02-01T09:30:00+01:00",
                    durationMinutes = 30,
                ),
            ),
        )
        assertTrue(
            createError(
                CreateEventArgs(
                    title = "Vet",
                    start = "2026-02-01T09:00:00+01:00",
                    durationMinutes = 0,
                ),
            ).contains("durationMinutes must be between"),
        )
    }

    @Test
    fun `create rejects an end that is not after the start`() {
        assertEquals(
            "The end must be after the start.",
            createError(
                CreateEventArgs(
                    title = "Vet",
                    start = "2026-02-01T09:00:00+01:00",
                    end = "2026-02-01T08:59:00+01:00",
                ),
            ),
        )
    }

    @Test
    fun `create rejects an event longer than seven days`() {
        val message = createError(
            CreateEventArgs(
                title = "Conference",
                start = "2026-02-01T09:00:00+01:00",
                end = "2026-02-09T09:00:00+01:00",
            ),
        )

        assertTrue(message.contains("at most 7 days"))
    }

    @Test
    fun `an all-day event uses UTC midnights and ignores the local offset`() {
        val fromDate = draft(CreateEventArgs(title = "Birthday", start = "2026-03-15", allDay = true))
        assertEquals(utcMidnight("2026-03-15T00:00:00Z"), fromDate.begin)
        assertEquals(utcMidnight("2026-03-16T00:00:00Z"), fromDate.end)
        assertTrue(fromDate.allDay)

        // 23:00 local on the 15th is still the 15th in Budapest, so the same UTC midnight.
        val fromOffset = draft(
            CreateEventArgs(
                title = "Birthday",
                start = "2026-03-15T23:00:00+01:00",
                allDay = true,
            ),
        )
        assertEquals(utcMidnight("2026-03-15T00:00:00Z"), fromOffset.begin)

        val twoDays = draft(
            CreateEventArgs(
                title = "Trip",
                start = "2026-03-15",
                end = "2026-03-17",
                allDay = true,
            ),
        )
        assertEquals(utcMidnight("2026-03-17T00:00:00Z"), twoDays.end)
    }

    @Test
    fun `an all-day event refuses a duration and a span over a week`() {
        assertEquals(
            "An all-day event takes an end date, not durationMinutes.",
            createError(
                CreateEventArgs(
                    title = "Birthday",
                    start = "2026-03-15",
                    allDay = true,
                    durationMinutes = 60,
                ),
            ),
        )
        assertTrue(
            createError(
                CreateEventArgs(
                    title = "Trip",
                    start = "2026-03-01",
                    end = "2026-03-10",
                    allDay = true,
                ),
            ).contains("at most 7 days"),
        )
    }

    @Test
    fun `attendees are recorded in the description because no invitation exists`() {
        val draft = draft(
            CreateEventArgs(
                title = "Vet",
                start = "2026-02-01T09:00:00+01:00",
                description = "Bring the forms",
                attendees = " Anna, Béla ",
            ),
        )

        assertEquals(
            "Bring the forms\n\n${CalendarWrites.ATTENDEES_PREFIX}Anna, Béla",
            draft.description,
        )
        assertEquals("Anna, Béla", draft.attendees)

        val withoutBody = draft(
            CreateEventArgs(
                title = "Vet",
                start = "2026-02-01T09:00:00+01:00",
                attendees = "Anna",
            ),
        )
        assertEquals("${CalendarWrites.ATTENDEES_PREFIX}Anna", withoutBody.description)
    }

    @Test
    fun `a plain description keeps no attendees note`() {
        val draft = draft(
            CreateEventArgs(
                title = "Vet",
                start = "2026-02-01T09:00:00+01:00",
                description = "  Bring the forms  ",
            ),
        )

        assertEquals("Bring the forms", draft.description)
    }

    @Test
    fun `create rejects text over its caps`() {
        assertTrue(
            createError(
                CreateEventArgs(
                    title = "x".repeat(CalendarWrites.MAX_TITLE + 1),
                    start = "2026-02-01T09:00:00+01:00",
                ),
            ).contains("title can be at most"),
        )
        assertTrue(
            createError(
                CreateEventArgs(
                    title = "Vet",
                    start = "2026-02-01T09:00:00+01:00",
                    description = "x".repeat(CalendarWrites.MAX_DESCRIPTION),
                    attendees = "Anna",
                ),
            ).contains("description plus the attendees note"),
        )
    }

    // ------------------------------------------------------------------ update

    @Test
    fun `a new start keeps the old duration`() {
        val result = CalendarWrites.update(
            UpdateEventArgs(id = 7L, start = "2026-02-01T16:00:00+01:00"),
            snapshot(),
            zone,
        )

        assertTrue(result is CalendarWrites.UpdateResult.Ok)
        val changes = (result as CalendarWrites.UpdateResult.Ok).changes
        assertEquals(at("2026-02-01T16:00:00+01:00"), changes.begin)
        assertEquals(at("2026-02-01T17:00:00+01:00"), changes.end)
        assertNull(changes.title)
    }

    @Test
    fun `a new end reshapes the event without moving its start`() {
        val result = CalendarWrites.update(
            UpdateEventArgs(id = 7L, end = "2026-02-01T11:30:00+01:00"),
            snapshot(),
            zone,
        ) as CalendarWrites.UpdateResult.Ok

        assertNull(result.changes.begin)
        assertEquals(at("2026-02-01T11:30:00+01:00"), result.changes.end)
    }

    @Test
    fun `update needs at least one real change`() {
        val empty = CalendarWrites.update(UpdateEventArgs(id = 7L), snapshot(), zone)
        assertTrue(empty is CalendarWrites.UpdateResult.NoChange)
        assertTrue(
            (empty as CalendarWrites.UpdateResult.NoChange).message.contains("Nothing to update"),
        )

        val identical = CalendarWrites.update(
            UpdateEventArgs(id = 7L, title = "Standup", start = "2026-02-01T09:00:00+01:00"),
            snapshot(),
            zone,
        )
        assertTrue(identical is CalendarWrites.UpdateResult.NoChange)
        assertTrue(
            (identical as CalendarWrites.UpdateResult.NoChange).message.contains("already matches"),
        )
    }

    @Test
    fun `update keeps the fields it was not given`() {
        val result = CalendarWrites.update(
            UpdateEventArgs(id = 7L, title = "Standup moved"),
            snapshot(),
            zone,
        ) as CalendarWrites.UpdateResult.Ok

        assertEquals(
            CalendarWrites.UpdateChanges(title = "Standup moved"),
            result.changes,
        )
    }

    @Test
    fun `update allows clearing a place but not a title`() {
        val cleared = CalendarWrites.update(
            UpdateEventArgs(id = 7L, location = ""),
            snapshot(),
            zone,
        ) as CalendarWrites.UpdateResult.Ok
        assertEquals("", cleared.changes.location)

        assertTrue(
            updateError(UpdateEventArgs(id = 7L, title = "  "), snapshot())
                .contains("title cannot be blank"),
        )
    }

    @Test
    fun `update rejects conflicting or backwards times`() {
        assertEquals(
            "Give end or durationMinutes, not both.",
            updateError(
                UpdateEventArgs(
                    id = 7L,
                    end = "2026-02-01T11:00:00+01:00",
                    durationMinutes = 30,
                ),
                snapshot(),
            ),
        )
        assertEquals(
            "The end must be after the start.",
            updateError(
                UpdateEventArgs(id = 7L, end = "2026-02-01T08:00:00+01:00"),
                snapshot(),
            ),
        )
    }

    @Test
    fun `an all-day edit is normalised to a UTC midnight`() {
        val allDay = snapshot(
            begin = utcMidnight("2026-03-15T00:00:00Z"),
            end = utcMidnight("2026-03-16T00:00:00Z"),
            allDay = true,
            title = "Birthday",
        )
        val result = CalendarWrites.update(
            UpdateEventArgs(id = 7L, start = "2026-03-20T18:00:00+01:00"),
            allDay,
            zone,
        ) as CalendarWrites.UpdateResult.Ok

        assertEquals(utcMidnight("2026-03-20T00:00:00Z"), result.changes.begin)
        assertEquals(utcMidnight("2026-03-21T00:00:00Z"), result.changes.end)
    }

    // ------------------------------------------------------------------ delete

    @Test
    fun `one occurrence of a repeating series is refused with a reason`() {
        val message = CalendarWrites.deleteScopeError(CalendarWrites.SCOPE_SINGLE, recurring = true)

        assertTrue(message.orEmpty().contains("whole repeating series"))
        assertNull(CalendarWrites.deleteScopeError(CalendarWrites.SCOPE_SINGLE, recurring = false))
        assertNull(CalendarWrites.deleteScopeError(CalendarWrites.SCOPE_ALL, recurring = true))
        assertNull(CalendarWrites.deleteScopeError("", recurring = true))
        assertTrue(
            CalendarWrites.deleteScopeError("weird", recurring = false).orEmpty().contains("Unknown scope"),
        )
    }

    // -------------------------------------------------------------------- undo

    @Test
    fun `a delete is undoable for exactly 24 hours`() {
        val deletedAt = at("2026-02-01T09:00:00+01:00")
        val record = snapshot(deletedAt = deletedAt)
        val deadline = CalendarWrites.undoUntil(deletedAt)

        assertEquals(deletedAt + CalendarWrites.UNDO_WINDOW_MS, deadline)
        assertNull(CalendarWrites.undoBlockedReason(record, deletedAt))
        assertNull(CalendarWrites.undoBlockedReason(record, deadline))
        assertTrue(
            CalendarWrites.undoBlockedReason(record, deadline + 1)
                .orEmpty().contains("undo window"),
        )
        assertTrue(
            CalendarWrites.undoBlockedReason(record, deletedAt - 1)
                .orEmpty().contains("future"),
        )
        assertTrue(
            CalendarWrites.undoBlockedReason(snapshot(deletedAt = 0L), deletedAt)
                .orEmpty().contains("no undo record"),
        )
    }

    @Test
    fun `pruning drops expired records and keeps the newest ten`() {
        val now = at("2026-02-10T12:00:00+01:00")
        val fresh = (1..12).map { index ->
            snapshot(title = "Event $index", deletedAt = now - index * 1_000L)
        }
        val expired = snapshot(
            title = "Old",
            deletedAt = now - CalendarWrites.UNDO_WINDOW_MS - 1,
        )

        val pruned = CalendarWrites.prune(fresh + expired, now)

        assertEquals(CalendarWrites.MAX_UNDO_RECORDS, pruned.size)
        assertEquals("Event 1", pruned.first().title)
        assertFalse(pruned.any { it.title == "Old" })
    }

    @Test
    fun `a restore draft keeps the event and its calendar`() {
        val record = snapshot(allDay = true, title = "")

        val draft = CalendarWrites.restoreDraft(record)

        assertEquals("Untitled event", draft.title)
        assertEquals(record.begin, draft.begin)
        assertEquals(record.end, draft.end)
        assertEquals(record.calendarId, draft.calendarId)
        assertTrue(draft.allDay)
        assertEquals("", draft.calendarName)
    }

    // ------------------------------------------------------- calendar and grant

    private val personal = CalendarOption(1L, "Personal", "me@example.org", writable = true, primary = false)
    private val work = CalendarOption(2L, "Work", "me@example.org", writable = true, primary = true)
    private val shared = CalendarOption(3L, "Holidays", "someone@example.org", writable = false, primary = false)
    private val options = listOf(personal, work, shared)

    private fun choiceError(choice: CalendarWrites.CalendarChoice): String {
        assertTrue("expected an invalid choice, got $choice", choice is CalendarWrites.CalendarChoice.Invalid)
        return (choice as CalendarWrites.CalendarChoice.Invalid).message
    }

    @Test
    fun `a calendar id wins over a name and read-only calendars are refused`() {
        val byId = CalendarWrites.chooseCalendar(options, 1L, "Work")
        assertEquals(personal, (byId as CalendarWrites.CalendarChoice.Ok).option)

        assertTrue(choiceError(CalendarWrites.chooseCalendar(options, 3L, "")).contains("read-only"))
        assertTrue(
            choiceError(CalendarWrites.chooseCalendar(options, 99L, "")).contains("No calendar with id 99"),
        )
    }

    @Test
    fun `a calendar name must match exactly one writable calendar`() {
        val byName = CalendarWrites.chooseCalendar(options, null, "work")
        assertEquals(work, (byName as CalendarWrites.CalendarChoice.Ok).option)

        assertTrue(
            choiceError(CalendarWrites.chooseCalendar(options, null, "Holidays")).contains("read-only"),
        )
        val missing = choiceError(CalendarWrites.chooseCalendar(options, null, "Gym"))
        assertTrue(missing.contains("No calendar named"))
        assertTrue(missing.contains("Personal"))
    }

    @Test
    fun `an ambiguous name asks for the id`() {
        val twins = options + CalendarOption(4L, "Work", "other@example.org", writable = true)

        val message = choiceError(CalendarWrites.chooseCalendar(twins, null, "Work"))

        assertTrue(message.contains("More than one calendar is named"))
        assertTrue(message.contains("calendarId"))
    }

    @Test
    fun `the default target is the primary writable calendar`() {
        val primary = CalendarWrites.chooseCalendar(options, null, "")
        assertEquals(work, (primary as CalendarWrites.CalendarChoice.Ok).option)

        val noPrimary = CalendarWrites.chooseCalendar(listOf(personal, shared), null, "")
        assertEquals(personal, (noPrimary as CalendarWrites.CalendarChoice.Ok).option)
    }

    @Test
    fun `a phone with no writable calendar is explained`() {
        val message = choiceError(CalendarWrites.chooseCalendar(listOf(shared), null, ""))

        assertTrue(message.contains("No writable calendar"))
    }

    @Test
    fun `a missing write grant never pretends reads are broken`() {
        assertNull(CalendarWrites.writeBlockedReason(writeGranted = true, readGranted = false))
        assertNull(CalendarWrites.writeBlockedReason(writeGranted = true, readGranted = true))

        val readOnly = CalendarWrites.writeBlockedReason(writeGranted = false, readGranted = true)
        assertTrue(readOnly.orEmpty().contains("Calendar changes are not allowed"))

        val nothing = CalendarWrites.writeBlockedReason(writeGranted = false, readGranted = false)
        assertTrue(nothing.orEmpty().contains("Calendar access is missing"))
    }
}
