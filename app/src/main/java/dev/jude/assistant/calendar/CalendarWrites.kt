package dev.jude.assistant.calendar

import dev.jude.contracts.CalendarWriteLimits
import dev.jude.contracts.CreateEventArgs
import dev.jude.contracts.UpdateEventArgs
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import kotlinx.serialization.Serializable



/**
 * One event row as the provider had it. Kept as the undo record for a delete, and read before an
 * edit so a new start can keep the old length. It never carries attendee rows: a normal app cannot
 * re-invite people, so restoring puts the event back and leaves invitations alone.
 */
@Serializable
data class CalendarEventSnapshot(
    val eventId: Long = 0L,
    val calendarId: Long = 0L,
    val title: String = "",
    val begin: Long = 0L,
    val end: Long = 0L,
    val allDay: Boolean = false,
    val location: String = "",
    val description: String = "",
    val timezone: String = "",
    /** True when the series has an RRULE; the provider can only delete the whole series. */
    val recurring: Boolean = false,
    /** Set when the delete happened; zero for a row read only to validate an edit. */
    val deletedAt: Long = 0L,
)

/** One writable target as the provider lists it; the app convention is display name plus account. */
data class CalendarOption(
    val id: Long = 0L,
    val name: String = "",
    val account: String = "",
    val writable: Boolean = false,
    val primary: Boolean = false,
)

/**
 * Pure calendar write logic: argument validation, all-day normalisation, description composition,
 * calendar choice, and the 24-hour undo window. [CalendarWriter] only talks to the provider and
 * `CalendarActions` only builds results, so the rules that are easy to get wrong are testable
 * off-device with a fixed [ZoneId].
 *
 * All-day events follow the read path: their bounds are UTC midnights, so a date never shifts for
 * a zone east or west of UTC.
 */
object CalendarWrites {

    const val MAX_TITLE = CalendarWriteLimits.TITLE_MAX
    const val MAX_LOCATION = CalendarWriteLimits.LOCATION_MAX
    const val MAX_DESCRIPTION = CalendarWriteLimits.DESCRIPTION_MAX
    const val MAX_ATTENDEES = CalendarWriteLimits.ATTENDEES_MAX
    const val MAX_CALENDAR_NAME = CalendarWriteLimits.CALENDAR_NAME_MAX
    const val MAX_DURATION_MINUTES = CalendarWriteLimits.DURATION_MAX_MINUTES
    const val DEFAULT_DURATION_MINUTES = CalendarWriteLimits.DURATION_DEFAULT_MINUTES
    const val UNDO_WINDOW_MS = CalendarWriteLimits.UNDO_WINDOW_MS
    const val MAX_UNDO_RECORDS = CalendarWriteLimits.UNDO_MAX_RECORDS

    const val ACTION_CREATED = "created"
    const val ACTION_UPDATED = "updated"
    const val ACTION_DELETED = "deleted"
    const val ACTION_RESTORED = "restored"

    const val SCOPE_ALL = "all"
    const val SCOPE_SINGLE = "single"

    /** Attendee names cannot be invited, so they are recorded in the event text instead. */
    const val ATTENDEES_PREFIX = "Attendees (no invitation was sent): "

    private const val MINUTE_MS = 60_000L
    private const val DAY_MS = 24L * 60 * 60 * 1000
    private const val MAX_DURATION_MS = MAX_DURATION_MINUTES * MINUTE_MS

    /** A validated create: absolute bounds, composed text, and the requested calendar. */
    data class Draft(
        val title: String,
        val begin: Long,
        val end: Long,
        val allDay: Boolean,
        val location: String,
        val description: String,
        val calendarId: Long?,
        val calendarName: String,
        val attendees: String = "",
    )

    sealed interface DraftResult {
        data class Ok(val draft: Draft) : DraftResult
        data class Invalid(val message: String) : DraftResult
    }

    /** Only the fields that really change are non-null. */
    data class UpdateChanges(
        val title: String? = null,
        val begin: Long? = null,
        val end: Long? = null,
        val location: String? = null,
        val description: String? = null,
    ) {
        fun isEmpty(): Boolean =
            title == null && begin == null && end == null && location == null && description == null
    }

    sealed interface UpdateResult {
        data class Ok(val changes: UpdateChanges) : UpdateResult
        data class Invalid(val message: String) : UpdateResult
        /** Nothing changed: the caller sends no update and says why. */
        data class NoChange(val message: String) : UpdateResult
    }

    sealed interface CalendarChoice {
        data class Ok(val option: CalendarOption) : CalendarChoice
        data class Invalid(val message: String) : CalendarChoice
    }

    fun create(args: CreateEventArgs, zone: ZoneId): DraftResult {
        val title = args.title.trim()
        if (title.isEmpty()) return DraftResult.Invalid("A calendar event needs a title.")
        if (title.length > MAX_TITLE) {
            return DraftResult.Invalid("The event title can be at most $MAX_TITLE characters.")
        }
        val location = args.location.trim()
        if (location.length > MAX_LOCATION) {
            return DraftResult.Invalid("The event location can be at most $MAX_LOCATION characters.")
        }
        val startText = args.start.trim()
        if (startText.isEmpty()) {
            return DraftResult.Invalid(
                "A calendar event needs a start time. Use RFC3339 with an offset, e.g. " +
                    "2026-02-01T09:00:00+01:00, or a date for an all-day event.",
            )
        }
        val startMillis = CalendarEvents.parseTime(startText, zone)
            ?: return DraftResult.Invalid(
                "Could not read start \"$startText\". Use RFC3339 with an offset, e.g. " +
                    "2026-02-01T09:00:00+01:00, or a date for an all-day event.",
            )
        val endText = args.end.trim()
        val duration = args.durationMinutes
        if (endText.isNotEmpty() && duration != null) {
            return DraftResult.Invalid("Give end or durationMinutes, not both.")
        }
        if (duration != null && (duration < 1 || duration > MAX_DURATION_MINUTES)) {
            return DraftResult.Invalid(
                "durationMinutes must be between 1 and $MAX_DURATION_MINUTES.",
            )
        }
        if (args.allDay && duration != null) {
            return DraftResult.Invalid("An all-day event takes an end date, not durationMinutes.")
        }
        val begin: Long
        val end: Long
        if (args.allDay) {
            begin = utcMidnight(startMillis, zone)
            end = if (endText.isNotEmpty()) {
                val parsed = CalendarEvents.parseTime(endText, zone)
                    ?: return DraftResult.Invalid(
                        "Could not read end \"$endText\". Use a date such as 2026-02-02, or RFC3339.",
                    )
                utcMidnight(parsed, zone)
            } else {
                begin + DAY_MS
            }
        } else {
            begin = startMillis
            end = when {
                endText.isNotEmpty() -> CalendarEvents.parseTime(endText, zone)
                    ?: return DraftResult.Invalid(
                        "Could not read end \"$endText\". Use RFC3339 with an offset, e.g. " +
                            "2026-02-01T10:00:00+01:00.",
                    )
                duration != null -> begin + duration * MINUTE_MS
                else -> begin + DEFAULT_DURATION_MINUTES * MINUTE_MS
            }
        }
        if (end <= begin) return DraftResult.Invalid("The end must be after the start.")
        if (end - begin > MAX_DURATION_MS) {
            return DraftResult.Invalid(
                "An event can be at most ${MAX_DURATION_MINUTES / 1440} days long.",
            )
        }
        val attendees = args.attendees.trim()
        if (attendees.length > MAX_ATTENDEES) {
            return DraftResult.Invalid("The attendees note can be at most $MAX_ATTENDEES characters.")
        }
        val calendarName = args.calendarName.trim()
        if (calendarName.length > MAX_CALENDAR_NAME) {
            return DraftResult.Invalid(
                "The calendar name can be at most $MAX_CALENDAR_NAME characters.",
            )
        }
        val description = composeDescription(args.description, attendees)
        if (description.length > MAX_DESCRIPTION) {
            return DraftResult.Invalid(
                "The description plus the attendees note can be at most $MAX_DESCRIPTION characters.",
            )
        }
        return DraftResult.Ok(
            Draft(
                title = title,
                begin = begin,
                end = end,
                allDay = args.allDay,
                location = location,
                description = description,
                calendarId = args.calendarId,
                calendarName = calendarName,
                attendees = attendees,
            ),
        )
    }

    /**
     * Validates an edit against the event as it is now. A new start keeps the old duration unless
     * an end or a duration is also sent, so "move my 3pm to 4" does not silently shrink the event.
     */
    fun update(args: UpdateEventArgs, current: CalendarEventSnapshot, zone: ZoneId): UpdateResult {
        val title = args.title?.trim()
        if (title != null) {
            if (title.isEmpty()) {
                return UpdateResult.Invalid("The title cannot be blank. Use delete_event to remove the event.")
            }
            if (title.length > MAX_TITLE) {
                return UpdateResult.Invalid("The event title can be at most $MAX_TITLE characters.")
            }
        }
        val location = args.location?.trim()
        if (location != null && location.length > MAX_LOCATION) {
            return UpdateResult.Invalid("The event location can be at most $MAX_LOCATION characters.")
        }
        val description = args.description?.trim()
        if (description != null && description.length > MAX_DESCRIPTION) {
            return UpdateResult.Invalid("The event description can be at most $MAX_DESCRIPTION characters.")
        }
        val startText = args.start?.trim().orEmpty()
        val endText = args.end?.trim().orEmpty()
        val duration = args.durationMinutes
        if (endText.isNotEmpty() && duration != null) {
            return UpdateResult.Invalid("Give end or durationMinutes, not both.")
        }
        if (duration != null && (duration < 1 || duration > MAX_DURATION_MINUTES)) {
            return UpdateResult.Invalid("durationMinutes must be between 1 and $MAX_DURATION_MINUTES.")
        }
        var begin: Long? = null
        var end: Long? = null
        if (startText.isNotEmpty()) {
            val parsed = CalendarEvents.parseTime(startText, zone)
                ?: return UpdateResult.Invalid(
                    "Could not read start \"$startText\". Use RFC3339 with an offset, e.g. " +
                        "2026-02-01T09:00:00+01:00.",
                )
            begin = if (current.allDay) utcMidnight(parsed, zone) else parsed
        }
        if (endText.isNotEmpty()) {
            val parsed = CalendarEvents.parseTime(endText, zone)
                ?: return UpdateResult.Invalid(
                    "Could not read end \"$endText\". Use RFC3339 with an offset, e.g. " +
                        "2026-02-01T10:00:00+01:00.",
                )
            end = if (current.allDay) utcMidnight(parsed, zone) else parsed
        }
        val timeChanged = begin != null || end != null || duration != null
        if (!timeChanged && title == null && location == null && description == null) {
            return UpdateResult.NoChange(
                "Nothing to update: send title, start, end, durationMinutes, location, or description.",
            )
        }
        var changedBegin: Long? = null
        var changedEnd: Long? = null
        if (timeChanged) {
            val newBegin = begin ?: current.begin
            val newEnd = when {
                end != null -> end
                duration != null -> newBegin + duration * MINUTE_MS
                begin != null -> newBegin + (current.end - current.begin)
                else -> current.end
            }
            if (newEnd <= newBegin) return UpdateResult.Invalid("The end must be after the start.")
            if (newEnd - newBegin > MAX_DURATION_MS) {
                return UpdateResult.Invalid(
                    "An event can be at most ${MAX_DURATION_MINUTES / 1440} days long.",
                )
            }
            if (newBegin != current.begin) changedBegin = newBegin
            if (newEnd != current.end) changedEnd = newEnd
        }
        val changes = UpdateChanges(
            title = title?.takeIf { it != current.title },
            begin = changedBegin,
            end = changedEnd,
            location = location?.takeIf { it != current.location },
            description = description?.takeIf { it != current.description },
        )
        if (changes.isEmpty()) {
            return UpdateResult.NoChange("The event already matches these values.")
        }
        return UpdateResult.Ok(changes)
    }

    /** The draft a restore inserts: same fields, same calendar, a fresh provider id. */
    fun restoreDraft(record: CalendarEventSnapshot): Draft = Draft(
        title = record.title.ifBlank { "Untitled event" },
        begin = record.begin,
        end = record.end,
        allDay = record.allDay,
        location = record.location,
        description = record.description,
        calendarId = record.calendarId,
        calendarName = "",
    )

    /**
     * Why [scope] cannot be honoured for this event, or null when it can. The public provider API
     * deletes a whole event row, so one occurrence of a repeating series cannot be removed here.
     */
    fun deleteScopeError(scope: String, recurring: Boolean): String? {
        val normalized = scope.trim().lowercase(Locale.US)
        return when {
            normalized.isEmpty() || normalized == SCOPE_ALL -> null
            normalized == SCOPE_SINGLE && recurring ->
                "The Android calendar provider can only remove a whole repeating series from Jude, " +
                    "not one occurrence. Send scope all, or delete the single occurrence in the Calendar app."
            normalized == SCOPE_SINGLE -> null
            else -> "Unknown scope \"$scope\". Use all, or single for a one-off event."
        }
    }

    /** When a delete stops being undoable. */
    fun undoUntil(deletedAt: Long): Long = deletedAt + UNDO_WINDOW_MS

    /** Why [record] cannot be restored now, or null when it can. */
    fun undoBlockedReason(record: CalendarEventSnapshot, now: Long): String? {
        if (record.deletedAt <= 0L) return "That deletion has no undo record."
        val age = now - record.deletedAt
        return when {
            age < 0L ->
                "The undo record for \"${record.title}\" has a timestamp in the future, so it was not used."
            age > UNDO_WINDOW_MS ->
                "The 24-hour undo window for \"${record.title}\" has passed, so it cannot be put back."
            else -> null
        }
    }

    /** Live records, newest first, capped: expired snapshots are dropped before the cap applies. */
    fun prune(records: List<CalendarEventSnapshot>, now: Long): List<CalendarEventSnapshot> =
        records
            .filter { undoBlockedReason(it, now) == null }
            .sortedByDescending { it.deletedAt }
            .take(MAX_UNDO_RECORDS)

    /**
     * Why a write cannot run, or null when it can. Reads keep working with READ_CALENDAR alone, so
     * a missing write grant never blocks `calendar_events`.
     */
    fun writeBlockedReason(writeGranted: Boolean, readGranted: Boolean): String? = when {
        writeGranted -> null
        readGranted ->
            "Calendar changes are not allowed on this phone. Turn on Calendar changes in Action " +
                "permissions, Access, then try again."
        else ->
            "Calendar access is missing. Grant Calendar in Action permissions, then try again."
    }

    /**
     * Resolves the requested calendar: an id, otherwise a display name, otherwise the primary
     * writable calendar. A read-only or ambiguous target is an error rather than a guess.
     */
    fun chooseCalendar(options: List<CalendarOption>, id: Long?, name: String): CalendarChoice {
        val label = name.trim()
        if (id != null) {
            val match = options.firstOrNull { it.id == id }
                ?: return CalendarChoice.Invalid("No calendar with id $id is on this phone.")
            if (!match.writable) {
                return CalendarChoice.Invalid(
                    "The calendar \"${match.name}\" is read-only for Jude. Pick another one.",
                )
            }
            return CalendarChoice.Ok(match)
        }
        if (label.isNotEmpty()) {
            val matches = options.filter { it.name.equals(label, ignoreCase = true) }
            if (matches.isEmpty()) {
                val available = options.sortedBy { it.name.lowercase(Locale.US) }
                    .joinToString(", ") { it.name }
                    .ifEmpty { "none" }
                return CalendarChoice.Invalid(
                    "No calendar named \"$label\" is on this phone. Available: $available.",
                )
            }
            if (matches.size > 1) {
                val ids = matches.joinToString(", ") { "${it.name} (id ${it.id})" }
                return CalendarChoice.Invalid(
                    "More than one calendar is named \"$label\": $ids. Send calendarId instead.",
                )
            }
            val match = matches.single()
            if (!match.writable) {
                return CalendarChoice.Invalid(
                    "The calendar \"${match.name}\" is read-only for Jude. Pick another one.",
                )
            }
            return CalendarChoice.Ok(match)
        }
        val writable = options.filter { it.writable }
        val preferred = writable.firstOrNull { it.primary }
            ?: writable.sortedBy { it.name.lowercase(Locale.US) }.firstOrNull()
            ?: return CalendarChoice.Invalid(
                "No writable calendar is set up on this phone. Add an account in the Calendar app.",
            )
        return CalendarChoice.Ok(preferred)
    }

    /**
     * The body stored in the event. The phone has no invitation path, so attendee names are
     * appended with a note saying no invite was sent.
     */
    fun composeDescription(description: String, attendees: String): String {
        val body = description.trim()
        val people = attendees.trim()
        if (people.isEmpty()) return body
        val note = ATTENDEES_PREFIX + people
        return if (body.isEmpty()) note else "$body\n\n$note"
    }

    /** UTC midnight of the date [millis] falls on in [zone]; the provider's all-day convention. */
    fun utcMidnight(millis: Long, zone: ZoneId): Long =
        Instant.ofEpochMilli(millis)
            .atZone(zone)
            .toLocalDate()
            .atStartOfDay(ZoneOffset.UTC)
            .toInstant()
            .toEpochMilli()
}
