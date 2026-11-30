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
    /** True when the series has an RRULE; a single occurrence becomes a canceled exception. */
    val recurring: Boolean = false,
    /** The provider `BEGIN` of the one occurrence a single-occurrence delete removed, or zero. */
    val instanceStart: Long = 0L,
    /** True when only one occurrence was removed, so a restore must not recreate the series. */
    val singleOccurrence: Boolean = false,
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

    /**
     * Names without an email cannot become attendee rows, so they are recorded in the event text.
     * Names with an email are provider attendees and are not repeated here.
     */
    const val ATTENDEES_PREFIX = "Attendees (name only, no email, so no invitation): "

    const val MISSING_INSTANCE_MESSAGE =
        "To delete one occurrence of a repeating event, read calendar_events first and send " +
            "instanceStart with that occurrence's startAt in epoch millis."

    const val SINGLE_UNDO_MESSAGE =
        "That delete removed one occurrence only. undo_event_delete cannot put it back; " +
            "add it in the Calendar app if needed."

    const val SINGLE_FAILED_MESSAGE =
        "The Android calendar provider did not remove that one occurrence, so Jude is not " +
            "reporting a delete. The rest of the series is untouched; try the Calendar app."

    /** `CalendarContract.Events.STATUS_CANCELED`, mirrored so this file stays Android-free. */
    const val INSTANCE_STATUS_CANCELED = 2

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
        val attendees: List<CalendarAttendee> = emptyList(),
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
        /** A refusal that carries the reason shown to the caller. */
        sealed interface Rejected : UpdateResult {
            val message: String
        }
        data class Invalid(override val message: String) : Rejected
        /** Nothing changed: the caller sends no update and says why. */
        data class NoChange(override val message: String) : Rejected
    }

    sealed interface CalendarChoice {
        data class Ok(val option: CalendarOption) : CalendarChoice
        data class Invalid(val message: String) : CalendarChoice
    }

    fun create(args: CreateEventArgs, zone: ZoneId): DraftResult {
        val title = args.title.trim()
        val location = args.location.trim()
        val startText = args.start.trim()
        val endText = args.end.trim()
        val duration = args.durationMinutes
        val attendees = CalendarAttendees.parse(args.attendees)
        val calendarName = args.calendarName.trim()
        val description = composeDescription(args.description, attendees)
        val problem = draftTextProblem(args, description) ?: draftTimeProblem(args)
        if (problem != null) return DraftResult.Invalid(problem)
        val startMillis = CalendarEvents.parseTime(startText, zone)
            ?: return DraftResult.Invalid(
                "Could not read start \"$startText\". Use RFC3339 with an offset, e.g. " +
                    "2026-02-01T09:00:00+01:00, or a date for an all-day event.",
            )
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

    /** Why the text fields of a new event cannot be used, or null when they all pass. */
    private fun draftTextProblem(args: CreateEventArgs, description: String): String? {
        val title = args.title.trim()
        if (title.isEmpty()) return "A calendar event needs a title."
        if (title.length > MAX_TITLE) return "The event title can be at most $MAX_TITLE characters."
        if (args.location.trim().length > MAX_LOCATION) {
            return "The event location can be at most $MAX_LOCATION characters."
        }
        if (args.attendees.trim().length > MAX_ATTENDEES) {
            return "The attendees note can be at most $MAX_ATTENDEES characters."
        }
        if (args.calendarName.trim().length > MAX_CALENDAR_NAME) {
            return "The calendar name can be at most $MAX_CALENDAR_NAME characters."
        }
        if (description.length > MAX_DESCRIPTION) {
            return "The description plus the attendees note can be at most $MAX_DESCRIPTION characters."
        }
        return null
    }

    /** Why the time fields of a new event cannot be used, or null when they all pass. */
    private fun draftTimeProblem(args: CreateEventArgs): String? {
        val duration = args.durationMinutes
        if (args.start.trim().isEmpty()) {
            return "A calendar event needs a start time. Use RFC3339 with an offset, e.g. " +
                "2026-02-01T09:00:00+01:00, or a date for an all-day event."
        }
        if (args.end.trim().isNotEmpty() && duration != null) {
            return "Give end or durationMinutes, not both."
        }
        if (duration != null && (duration < 1 || duration > MAX_DURATION_MINUTES)) {
            return "durationMinutes must be between 1 and $MAX_DURATION_MINUTES."
        }
        if (args.allDay && duration != null) {
            return "An all-day event takes an end date, not durationMinutes."
        }
        return null
    }

    /**
     * Validates an edit against the event as it is now. A new start keeps the old duration unless
     * an end or a duration is also sent, so "move my 3pm to 4" does not silently shrink the event.
     */
    fun update(args: UpdateEventArgs, current: CalendarEventSnapshot, zone: ZoneId): UpdateResult {
        val title = args.title?.trim()
        val location = args.location?.trim()
        val description = args.description?.trim()
        val startText = args.start?.trim().orEmpty()
        val endText = args.end?.trim().orEmpty()
        val duration = args.durationMinutes
        val problem = updateProblem(title, location, description, endText, duration)
        if (problem != null) return UpdateResult.Invalid(problem)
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
        val textChanged = title != null || location != null || description != null
        if (!timeChanged && !textChanged) {
            return UpdateResult.NoChange(
                "Nothing to update: send title, start, end, durationMinutes, location, or description.",
            )
        }
        var changedBegin: Long? = null
        var changedEnd: Long? = null
        if (timeChanged) {
            when (val time = timeChanges(begin, end, duration, current)) {
                is TimeChange.Invalid -> return UpdateResult.Invalid(time.message)
                is TimeChange.Changed -> {
                    changedBegin = time.begin
                    changedEnd = time.end
                }
            }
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

    /** The new bounds after an edit, or the reason the requested times cannot be used. */
    private sealed interface TimeChange {
        data class Invalid(val message: String) : TimeChange
        data class Changed(val begin: Long?, val end: Long?) : TimeChange
    }

    private fun timeChanges(
        begin: Long?,
        end: Long?,
        duration: Int?,
        current: CalendarEventSnapshot,
    ): TimeChange {
        val newBegin = begin ?: current.begin
        val newEnd = when {
            end != null -> end
            duration != null -> newBegin + duration * MINUTE_MS
            begin != null -> newBegin + (current.end - current.begin)
            else -> current.end
        }
        if (newEnd <= newBegin) return TimeChange.Invalid("The end must be after the start.")
        if (newEnd - newBegin > MAX_DURATION_MS) {
            return TimeChange.Invalid(
                "An event can be at most ${MAX_DURATION_MINUTES / 1440} days long.",
            )
        }
        return TimeChange.Changed(
            begin = newBegin.takeIf { it != current.begin },
            end = newEnd.takeIf { it != current.end },
        )
    }

    /** Why the text fields of an edit cannot be used, or null when they all pass. */
    private fun updateProblem(
        title: String?,
        location: String?,
        description: String?,
        endText: String,
        duration: Int?,
    ): String? {
        if (title != null) {
            if (title.isEmpty()) {
                return "The title cannot be blank. Use delete_event to remove the event."
            }
            if (title.length > MAX_TITLE) {
                return "The event title can be at most $MAX_TITLE characters."
            }
        }
        if (location != null && location.length > MAX_LOCATION) {
            return "The event location can be at most $MAX_LOCATION characters."
        }
        if (description != null && description.length > MAX_DESCRIPTION) {
            return "The event description can be at most $MAX_DESCRIPTION characters."
        }
        if (endText.isNotEmpty() && duration != null) return "Give end or durationMinutes, not both."
        if (duration != null && (duration < 1 || duration > MAX_DURATION_MINUTES)) {
            return "durationMinutes must be between 1 and $MAX_DURATION_MINUTES."
        }
        return null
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

    /** What a delete removes, after the scope and the named occurrence are checked. */
    sealed interface DeletePlan {
        data class WholeEvent(val scope: String) : DeletePlan
        data class SingleOccurrence(val instanceStart: Long) : DeletePlan
        data class Refused(val message: String) : DeletePlan
    }

    /**
     * Resolves `scope` against the event. A single occurrence of a repeating series needs
     * [instanceStart] from `calendar_events`; without it the caller is told how to find it rather
     * than guessing an occurrence.
     */
    fun deletePlan(scope: String, recurring: Boolean, instanceStart: Long?): DeletePlan {
        val normalized = scope.trim().lowercase(Locale.US)
        val start = instanceStart ?: 0L
        return when {
            normalized.isEmpty() || normalized == SCOPE_ALL -> DeletePlan.WholeEvent(SCOPE_ALL)
            normalized == SCOPE_SINGLE && recurring && start <= 0L ->
                DeletePlan.Refused(MISSING_INSTANCE_MESSAGE)
            normalized == SCOPE_SINGLE && recurring -> DeletePlan.SingleOccurrence(start)
            normalized == SCOPE_SINGLE -> DeletePlan.WholeEvent(SCOPE_SINGLE)
            else ->
                DeletePlan.Refused("Unknown scope \"$scope\". Use all, or single for one occurrence.")
        }
    }

    /**
     * True when an `Instances` row still represents an active occurrence. The provider keeps a
     * canceled exception in `Instances` with a canceled status, so a row alone is not enough.
     */
    fun instanceActive(status: Int?): Boolean = status != INSTANCE_STATUS_CANCELED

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

    /**
     * Why `undo_event_delete` cannot put [record] back, or null when it can. A single occurrence
     * has no restore path; the message says so instead of recreating the whole series.
     */
    fun undoProblem(record: CalendarEventSnapshot, now: Long): String? =
        if (record.singleOccurrence) SINGLE_UNDO_MESSAGE else undoBlockedReason(record, now)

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
        return when {
            id != null -> optionById(options, id)
            label.isNotEmpty() -> optionByName(options, label)
            else -> preferredCalendar(options)
        }
    }

    private fun optionById(options: List<CalendarOption>, id: Long): CalendarChoice {
        val match = options.firstOrNull { it.id == id }
            ?: return CalendarChoice.Invalid("No calendar with id $id is on this phone.")
        if (!match.writable) return readOnly(match)
        return CalendarChoice.Ok(match)
    }

    private fun optionByName(options: List<CalendarOption>, label: String): CalendarChoice {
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
        if (!match.writable) return readOnly(match)
        return CalendarChoice.Ok(match)
    }

    private fun preferredCalendar(options: List<CalendarOption>): CalendarChoice {
        val writable = options.filter { it.writable }
        val preferred = writable.firstOrNull { it.primary }
            ?: writable.sortedBy { it.name.lowercase(Locale.US) }.firstOrNull()
            ?: return CalendarChoice.Invalid(
                "No writable calendar is set up on this phone. Add an account in the Calendar app.",
            )
        return CalendarChoice.Ok(preferred)
    }

    private fun readOnly(match: CalendarOption): CalendarChoice = CalendarChoice.Invalid(
        "The calendar \"${match.name}\" is read-only for Jude. Pick another one.",
    )

    /**
     * The body stored in the event. Only attendee names without an email are appended, because
     * those are the people the event text has to stand in for.
     */
    fun composeDescription(description: String, attendees: List<CalendarAttendee>): String {
        val body = description.trim()
        val names = CalendarAttendees.nameOnly(attendees).joinToString(", ") { it.name }
        if (names.isEmpty()) return body
        val note = ATTENDEES_PREFIX + names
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
