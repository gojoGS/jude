package dev.jude.assistant

import dev.jude.assistant.calendar.CalendarAttendee
import dev.jude.assistant.calendar.CalendarAttendees
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test


class CalendarAttendeesTest {

    @Test
    fun `parses names with addresses, bare addresses, and names alone`() {
        val people = CalendarAttendees.parse(
            "Anna <anna@example.org>, bela@example.org; Cyrus\nDora <dora@example.org>",
        )

        assertEquals(
            listOf(
                CalendarAttendee(name = "Anna", email = "anna@example.org"),
                CalendarAttendee(email = "bela@example.org"),
                CalendarAttendee(name = "Cyrus"),
                CalendarAttendee(name = "Dora", email = "dora@example.org"),
            ),
            people,
        )
        assertEquals(
            listOf(CalendarAttendee(name = "Cyrus")),
            CalendarAttendees.nameOnly(people),
        )
    }

    @Test
    fun `an address that cannot be used stays a name`() {
        assertEquals(
            listOf(CalendarAttendee(name = "Anna <not an address>")),
            CalendarAttendees.parse("Anna <not an address>"),
        )
        assertEquals(
            listOf(CalendarAttendee(name = "anna at example")),
            CalendarAttendees.parse("anna at example"),
        )
    }

    @Test
    fun `addresses dedupe ignoring case and names dedupe exactly`() {
        val people = CalendarAttendees.parse(
            "Anna <Anna@Example.org>, anna@example.org, Cyrus, cyrus",
        )

        assertEquals(
            listOf(
                CalendarAttendee(name = "Anna", email = "Anna@Example.org"),
                CalendarAttendee(name = "Cyrus"),
            ),
            people,
        )
    }

    @Test
    fun `an empty argument and stray separators yield nobody`() {
        assertEquals(emptyList<CalendarAttendee>(), CalendarAttendees.parse(""))
        assertEquals(emptyList<CalendarAttendee>(), CalendarAttendees.parse(" , ;\n "))
    }

    @Test
    fun `the note separates queued emails, name-only people, and refused rows`() {
        val stored = listOf(CalendarAttendee(name = "Anna", email = "anna@example.org"))
        val nameOnly = listOf(CalendarAttendee(name = "Béla"))
        val failed = listOf(CalendarAttendee(email = "cyrus@example.org"))

        val note = CalendarAttendees.note(stored, failed, nameOnly)

        assertTrue(note.contains("Invited by email"))
        assertTrue(note.contains("Anna <anna@example.org>"))
        assertTrue(note.contains("when it syncs"))
        assertFalse(note.contains("invitation was sent"))
        assertTrue(note.contains("Name only, no email, so no invitation: Béla"))
        assertTrue(note.contains("did not store: cyrus@example.org"))
        assertEquals("", CalendarAttendees.note(emptyList(), emptyList(), emptyList()))
    }
}
