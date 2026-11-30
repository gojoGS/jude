package dev.jude.assistant

import dev.jude.assistant.calendar.CalendarEvent
import dev.jude.assistant.calendar.CalendarEvents
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CalendarEventsTest {

    private val zone = ZoneId.of("Europe/Budapest")

    private fun at(text: String): Long = OffsetDateTime.parse(text).toInstant().toEpochMilli()

    private fun event(
        begin: Long = at("2026-02-01T09:00:00+01:00"),
        end: Long = at("2026-02-01T10:00:00+01:00"),
        allDay: Boolean = false,
        title: String = "Standup",
        location: String = "",
        description: String = "",
        calendar: String = "Personal",
        organizer: String = "",
        selfStatus: Int = 0,
    ) = CalendarEvent(begin, end, allDay, title, location, description, calendar, organizer, selfStatus)

    private fun window(
        start: String? = null,
        end: String? = null,
        limit: Int? = null,
        now: Long = 1_800_000_000_000L,
    ): CalendarEvents.WindowResult = CalendarEvents.window(start, end, limit, now, zone)

    private fun ok(result: CalendarEvents.WindowResult): CalendarEvents.Window {
        assertTrue("expected a valid window, got $result", result is CalendarEvents.WindowResult.Ok)
        return (result as CalendarEvents.WindowResult.Ok).window
    }

    private fun invalid(result: CalendarEvents.WindowResult): String {
        assertTrue("expected an invalid window, got $result", result is CalendarEvents.WindowResult.Invalid)
        return (result as CalendarEvents.WindowResult.Invalid).message
    }

    @Test
    fun `default window is now to 24 hours later`() {
        val window = ok(window(now = 1_800_000_000_000L))

        assertEquals(1_800_000_000_000L, window.start)
        assertEquals(1_800_000_000_000L + 24L * 60 * 60 * 1000, window.end)
        assertEquals(CalendarEvents.DEFAULT_LIMIT, window.limit)
        assertTrue(window.defaulted)
    }

    @Test
    fun `an explicit start defaults the end to 24 hours after it`() {
        val start = "2026-02-01T09:00:00+01:00"
        val window = ok(window(start = start))

        assertEquals(at(start), window.start)
        assertEquals(at(start) + 24L * 60 * 60 * 1000, window.end)
        assertFalse(window.defaulted)
    }

    @Test
    fun `rfc3339 offsets are honoured`() {
        val window = ok(
            window(
                start = "2026-02-01T09:00:00+01:00",
                end = "2026-02-01T10:00:00Z",
            ),
        )

        assertEquals(Instant.parse("2026-02-01T08:00:00Z").toEpochMilli(), window.start)
        assertEquals(Instant.parse("2026-02-01T10:00:00Z").toEpochMilli(), window.end)
    }

    @Test
    fun `epoch millis are accepted for both bounds`() {
        val window = ok(window(start = "1769932800000", end = "1769936400000"))

        assertEquals(1_769_932_800_000L, window.start)
        assertEquals(1_769_936_400_000L, window.end)
    }

    @Test
    fun `an unreadable time is rejected with its argument named`() {
        assertTrue(invalid(window(start = "tomorrow")).contains("Could not read start"))
        assertTrue(invalid(window(end = "later")).contains("Could not read end"))
    }

    @Test
    fun `an end before or at the start is rejected`() {
        val start = "2026-02-01T09:00:00+01:00"

        assertEquals(
            "The end must be after the start.",
            invalid(window(start = start, end = "2026-02-01T08:59:59+01:00")),
        )
        assertEquals(
            "The end must be after the start.",
            invalid(window(start = start, end = start)),
        )
    }

    @Test
    fun `windows longer than 31 days are rejected and exactly 31 days pass`() {
        val start = 0L
        val max = 31L * 24 * 60 * 60 * 1000

        assertEquals(
            "The window can be at most 31 days. Ask for a shorter range or split it.",
            invalid(window(start = "0", end = "${max + 1}")),
        )
        assertEquals(max, ok(window(start = "0", end = "$max")).end)
    }

    @Test
    fun `limit defaults to 20 and is capped at 50`() {
        assertEquals(CalendarEvents.DEFAULT_LIMIT, ok(window()).limit)
        assertEquals(CalendarEvents.MAX_LIMIT, ok(window(limit = 200)).limit)
        assertEquals(7, ok(window(limit = 7)).limit)
        assertTrue(invalid(window(limit = 0)).contains("between 1 and 50"))
    }

    @Test
    fun `declined events are skipped unless requested`() {
        val rows = listOf(
            event(title = "Accepted", selfStatus = 1),
            event(title = "Declined", selfStatus = CalendarEvents.STATUS_DECLINED),
            event(title = "No status", selfStatus = 0),
        )

        assertEquals(
            listOf("Accepted", "No status"),
            CalendarEvents.select(rows, query = null, includeDeclined = false, limit = 20)
                .events.map { it.title },
        )
        assertEquals(
            listOf("Accepted", "Declined", "No status"),
            CalendarEvents.select(rows, query = null, includeDeclined = true, limit = 20)
                .events.map { it.title },
        )
    }

    @Test
    fun `query matches the title or description ignoring case and accents`() {
        val rows = listOf(
            event(title = "Pszichiátria kontroll", description = "Dr. Kovács"),
            event(title = "Dentist", description = "Időpont egyeztetés"),
            event(title = "Standup", description = "Sprint board"),
        )

        assertEquals(
            listOf("Pszichiátria kontroll"),
            CalendarEvents.select(rows, "pszichiatria", includeDeclined = false, limit = 20)
                .events.map { it.title },
        )
        assertEquals(
            listOf("Dentist"),
            CalendarEvents.select(rows, "IDOPONT", includeDeclined = false, limit = 20)
                .events.map { it.title },
        )
    }

    @Test
    fun `events sort by start and the limit reports truncation`() {
        val rows = listOf(
            event(begin = 300L, end = 400L, title = "Third"),
            event(begin = 100L, end = 200L, title = "First"),
            event(begin = 200L, end = 300L, title = "Second"),
        )

        val selected = CalendarEvents.select(rows, query = null, includeDeclined = false, limit = 2)

        assertEquals(listOf("First", "Second"), selected.events.map { it.title })
        assertEquals(3, selected.matched)
        assertTrue(selected.truncated)
    }

    @Test
    fun `timed events render local ISO with the requested offset`() {
        val start = at("2026-07-01T09:00:00+02:00")
        val event = event(begin = start, end = start + 60 * 60 * 1000)

        assertEquals("2026-07-01T09:00:00+02:00", CalendarEvents.startText(event, zone))
        assertEquals(
            "2026-07-01T07:00:00+00:00",
            CalendarEvents.startText(event, ZoneId.of("UTC")),
        )
    }

    @Test
    fun `a winter offset is rendered as plus one`() {
        val start = at("2026-01-15T09:00:00+01:00")

        assertEquals(
            "2026-01-15T09:00:00+01:00",
            CalendarEvents.isoText(start, zone),
        )
    }

    @Test
    fun `all-day events keep their UTC calendar date in a far-east zone`() {
        val midnight = Instant.parse("2026-03-15T00:00:00Z").toEpochMilli()
        val allDay = event(begin = midnight, end = midnight + 24L * 60 * 60 * 1000, allDay = true)

        assertEquals("2026-03-15", CalendarEvents.startText(allDay, ZoneId.of("Asia/Tokyo")))
        assertEquals("2026-03-16", CalendarEvents.endText(allDay, ZoneId.of("Asia/Tokyo")))
    }

    @Test
    fun `attendee status is rendered as words`() {
        assertEquals("accepted", CalendarEvents.statusLabel(1))
        assertEquals("declined", CalendarEvents.statusLabel(CalendarEvents.STATUS_DECLINED))
        assertEquals("tentative", CalendarEvents.statusLabel(4))
        assertEquals("none", CalendarEvents.statusLabel(0))
    }

    @Test
    fun `the spoken window label follows the local zone`() {
        val start = at("2026-02-01T09:00:00+01:00")

        assertEquals("2026-02-01 09:00", CalendarEvents.windowLabel(start, zone))
        assertEquals("2026-02-01 03:00", CalendarEvents.windowLabel(start, ZoneId.of("America/New_York")))
    }
}
