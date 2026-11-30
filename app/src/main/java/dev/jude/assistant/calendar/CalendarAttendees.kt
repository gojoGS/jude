package dev.jude.assistant.calendar

import java.util.Locale


/**
 * One person named on a new event. [email] is empty when the caller gave only a name, because that
 * person cannot become a provider attendee and is written into the description instead.
 */
data class CalendarAttendee(
    val name: String = "",
    val email: String = "",
) {
    val hasEmail: Boolean get() = email.isNotEmpty()

    /** `Name <email>`, the bare email, or the bare name, for a spoken result. */
    val label: String get() = when {
        email.isEmpty() -> name
        name.isEmpty() -> email
        else -> "$name <$email>"
    }
}

/**
 * Parses the free-form `attendees` argument: `Name <email>`, a bare address, or a name with no
 * address, separated by commas, semicolons, or newlines. A token with an `@` that is not a usable
 * address stays a name, so a broken address is never reported as invited.
 */
object CalendarAttendees {
    private val separators = Regex("[,;\\r\\n]+")
    private val angle = Regex("^(.*?)<([^<>]+)>$")
    private val address = Regex("^[^\\s@<>]+@[^\\s@<>]+$")

    fun parse(raw: String): List<CalendarAttendee> {
        val seen = HashSet<String>()
        val people = ArrayList<CalendarAttendee>()
        for (token in raw.split(separators)) {
            val person = parseOne(token) ?: continue
            val key = if (person.hasEmail) {
                "e:${person.email.lowercase(Locale.US)}"
            } else {
                "n:${person.name.lowercase(Locale.US)}"
            }
            if (seen.add(key)) people.add(person)
        }
        return people
    }

    /** The people with no address: their names are all the event can record. */
    fun nameOnly(people: List<CalendarAttendee>): List<CalendarAttendee> =
        people.filter { !it.hasEmail }

    /**
     * The spoken split between queued email invitations, names with no address, and rows the
     * provider refused. It never says an invitation was sent: the calendar app sends on sync.
     */
    fun note(
        stored: List<CalendarAttendee>,
        failed: List<CalendarAttendee>,
        nameOnly: List<CalendarAttendee>,
    ): String = buildList {
        if (stored.isNotEmpty()) {
            add(
                "Invited by email (your calendar app sends it when it syncs, if the provider " +
                    "and account allow invitations): " +
                    stored.joinToString(", ") { it.label } + ".",
            )
        }
        if (nameOnly.isNotEmpty()) {
            add(
                "Name only, no email, so no invitation: " +
                    nameOnly.joinToString(", ") { it.name } + ". Stored in the description.",
            )
        }
        if (failed.isNotEmpty()) {
            add(
                "The calendar provider did not store: " +
                    failed.joinToString(", ") { it.label } + ", so no invitation for them.",
            )
        }
    }.joinToString(" ")

    private fun parseOne(raw: String): CalendarAttendee? {
        val token = raw.trim().trim('"').trim()
        if (token.isEmpty()) return null
        angle.matchEntire(token)?.let { match ->
            val email = match.groupValues[2].trim()
            if (address.matches(email)) {
                return CalendarAttendee(name = match.groupValues[1].trim(), email = email)
            }
        }
        return if (address.matches(token)) {
            CalendarAttendee(email = token)
        } else {
            CalendarAttendee(name = token)
        }
    }
}

/** Which emailed attendees the provider accepted when an event was created, and which it refused. */
data class AttendeeWriteReport(
    val stored: List<CalendarAttendee> = emptyList(),
    val failed: List<CalendarAttendee> = emptyList(),
)
