package dev.jude.assistant.calendar

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.provider.CalendarContract
import java.time.ZoneId

/**
 * The provider half of the calendar writes: calendar lookup, one insert, one update, one delete,
 * and the row snapshot an edit or a delete needs. `CalendarContract.Instances` stays the read path;
 * writes go to `CalendarContract.Events`, which is the row a delete removes.
 *
 * This is blocking IPC, so it belongs on the bridge worker that runs [DeviceActions], never the
 * main thread. Every cursor is closed with `use`, and every value written is already validated by
 * [CalendarWrites], so nothing here decides policy.
 */
object CalendarWriter {

    /** Enough for a phone with many accounts; the picker message names only the first few. */
    private const val MAX_OPTIONS = 50

    private val calendarProjection = arrayOf(
        CalendarContract.Calendars._ID,
        CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
        CalendarContract.Calendars.ACCOUNT_NAME,
        CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL,
        CalendarContract.Calendars.IS_PRIMARY,
    )

    private val eventProjection = arrayOf(
        CalendarContract.Events._ID,
        CalendarContract.Events.CALENDAR_ID,
        CalendarContract.Events.TITLE,
        CalendarContract.Events.DTSTART,
        CalendarContract.Events.DTEND,
        CalendarContract.Events.DURATION,
        CalendarContract.Events.ALL_DAY,
        CalendarContract.Events.EVENT_LOCATION,
        CalendarContract.Events.DESCRIPTION,
        CalendarContract.Events.EVENT_TIMEZONE,
        CalendarContract.Events.RRULE,
    )

    /** Every calendar the provider knows, including read-only ones, so a target can be refused. */
    fun options(context: Context): List<CalendarOption> {
        val rows = ArrayList<CalendarOption>()
        context.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            calendarProjection,
            null,
            null,
            null,
        )?.use { cursor ->
            val idColumn = cursor.getColumnIndex(CalendarContract.Calendars._ID)
            val nameColumn = cursor.getColumnIndex(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME)
            val accountColumn = cursor.getColumnIndex(CalendarContract.Calendars.ACCOUNT_NAME)
            val accessColumn = cursor.getColumnIndex(CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL)
            val primaryColumn = cursor.getColumnIndex(CalendarContract.Calendars.IS_PRIMARY)
            while (cursor.moveToNext() && rows.size < MAX_OPTIONS) {
                val access = if (accessColumn >= 0) cursor.getInt(accessColumn) else 0
                rows.add(
                    CalendarOption(
                        id = if (idColumn >= 0) cursor.getLong(idColumn) else 0L,
                        name = textAt(cursor, nameColumn),
                        account = textAt(cursor, accountColumn),
                        writable = access >= CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR,
                        primary = if (primaryColumn >= 0) cursor.getInt(primaryColumn) == 1 else false,
                    ),
                )
            }
        }
        return rows
    }

    /** One event row, or null when the id is gone. Reads before an edit and before a delete. */
    fun snapshot(context: Context, eventId: Long): CalendarEventSnapshot? {
        val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId)
        context.contentResolver.query(uri, eventProjection, null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) return null
            val beginColumn = cursor.getColumnIndex(CalendarContract.Events.DTSTART)
            val endColumn = cursor.getColumnIndex(CalendarContract.Events.DTEND)
            val durationColumn = cursor.getColumnIndex(CalendarContract.Events.DURATION)
            val begin = if (beginColumn >= 0) cursor.getLong(beginColumn) else 0L
            // A recurring event stores DURATION instead of DTEND; a snapshot keeps a concrete end.
            val end = when {
                endColumn >= 0 && !cursor.isNull(endColumn) -> cursor.getLong(endColumn)
                durationColumn >= 0 && !cursor.isNull(durationColumn) ->
                    begin + durationMillis(cursor.getString(durationColumn))
                else -> begin
            }
            return CalendarEventSnapshot(
                eventId = eventId,
                calendarId = longAt(cursor, cursor.getColumnIndex(CalendarContract.Events.CALENDAR_ID)),
                title = textAt(cursor, cursor.getColumnIndex(CalendarContract.Events.TITLE)).trim(),
                begin = begin,
                end = end,
                allDay = intAt(cursor, cursor.getColumnIndex(CalendarContract.Events.ALL_DAY)) == 1,
                location = textAt(cursor, cursor.getColumnIndex(CalendarContract.Events.EVENT_LOCATION)).trim(),
                description = textAt(cursor, cursor.getColumnIndex(CalendarContract.Events.DESCRIPTION)),
                timezone = textAt(cursor, cursor.getColumnIndex(CalendarContract.Events.EVENT_TIMEZONE)),
                recurring = textAt(cursor, cursor.getColumnIndex(CalendarContract.Events.RRULE)).isNotEmpty(),
            )
        }
        return null
    }

    /**
     * Inserts one event and returns its provider id, or -1 when the provider kept nothing. An
     * all-day event is written with UTC midnights, matching what the read path renders.
     */
    fun insert(
        context: Context,
        draft: CalendarWrites.Draft,
        calendarId: Long,
        zone: ZoneId,
    ): Long {
        val values = ContentValues().apply {
            put(CalendarContract.Events.CALENDAR_ID, calendarId)
            put(CalendarContract.Events.TITLE, draft.title)
            put(CalendarContract.Events.DTSTART, draft.begin)
            put(CalendarContract.Events.DTEND, draft.end)
            put(CalendarContract.Events.ALL_DAY, if (draft.allDay) 1 else 0)
            put(CalendarContract.Events.EVENT_TIMEZONE, if (draft.allDay) "UTC" else zone.id)
            put(CalendarContract.Events.EVENT_LOCATION, draft.location)
            put(CalendarContract.Events.DESCRIPTION, draft.description)
            put(CalendarContract.Events.HAS_ALARM, 0)
        }
        val uri = context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
            ?: return -1L
        return ContentUris.parseId(uri)
    }

    /** The values for an edit; a null change is left out so the provider keeps its value. */
    fun updateValues(changes: CalendarWrites.UpdateChanges): ContentValues = ContentValues().apply {
        changes.title?.let { put(CalendarContract.Events.TITLE, it) }
        changes.begin?.let { put(CalendarContract.Events.DTSTART, it) }
        changes.end?.let { put(CalendarContract.Events.DTEND, it) }
        changes.location?.let { put(CalendarContract.Events.EVENT_LOCATION, it) }
        changes.description?.let { put(CalendarContract.Events.DESCRIPTION, it) }
    }

    /** Applies [values] to one event and returns the rows the provider changed. */
    fun update(context: Context, eventId: Long, values: ContentValues): Int =
        context.contentResolver.update(
            ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId),
            values,
            null,
            null,
        )

    /** Removes one event row and returns the rows the provider deleted. */
    fun delete(context: Context, eventId: Long): Int =
        context.contentResolver.delete(
            ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId),
            null,
            null,
        )

    /**
     * Inserts one attendee row per address, each in its own provider call. A rejected row is
     * reported, never rethrown, so the event that was already created is left intact.
     */
    fun insertAttendees(
        context: Context,
        eventId: Long,
        attendees: List<CalendarAttendee>,
    ): AttendeeWriteReport {
        val stored = ArrayList<CalendarAttendee>()
        val failed = ArrayList<CalendarAttendee>()
        for (person in attendees) {
            if (!person.hasEmail) continue
            val row = runCatching { insertAttendee(context, eventId, person) }.getOrNull()
            if (row != null) stored.add(person) else failed.add(person)
        }
        return AttendeeWriteReport(stored = stored, failed = failed)
    }

    private fun insertAttendee(context: Context, eventId: Long, person: CalendarAttendee): Uri? {
        val values = ContentValues().apply {
            put(CalendarContract.Attendees.EVENT_ID, eventId)
            put(CalendarContract.Attendees.ATTENDEE_EMAIL, person.email)
            if (person.name.isNotEmpty()) {
                put(CalendarContract.Attendees.ATTENDEE_NAME, person.name)
            }
            put(
                CalendarContract.Attendees.ATTENDEE_RELATIONSHIP,
                CalendarContract.Attendees.RELATIONSHIP_ATTENDEE,
            )
            put(CalendarContract.Attendees.ATTENDEE_TYPE, CalendarContract.Attendees.TYPE_REQUIRED)
            put(CalendarContract.Attendees.ATTENDEE_STATUS, CalendarContract.Attendees.ATTENDEE_STATUS_INVITED)
        }
        return context.contentResolver.insert(CalendarContract.Attendees.CONTENT_URI, values)
    }

    /**
     * Writes one canceled exception row for [instanceStart] and returns its provider id, or -1
     * when the provider kept nothing. The series event row is never touched.
     */
    fun cancelInstance(
        context: Context,
        event: CalendarEventSnapshot,
        instanceStart: Long,
        zone: ZoneId,
    ): Long {
        val length = (event.end - event.begin).coerceAtLeast(1L)
        val values = ContentValues().apply {
            put(CalendarContract.Events.DTSTART, instanceStart)
            put(CalendarContract.Events.DTEND, instanceStart + length)
            put(CalendarContract.Events.ALL_DAY, if (event.allDay) 1 else 0)
            put(
                CalendarContract.Events.EVENT_TIMEZONE,
                if (event.allDay) "UTC" else event.timezone.ifEmpty { zone.id },
            )
            put(CalendarContract.Events.TITLE, event.title)
            put(CalendarContract.Events.ORIGINAL_INSTANCE_TIME, instanceStart)
            put(CalendarContract.Events.STATUS, CalendarContract.Events.STATUS_CANCELED)
        }
        val uri = ContentUris.withAppendedId(
            CalendarContract.Events.CONTENT_EXCEPTION_URI,
            event.eventId,
        )
        val inserted = context.contentResolver.insert(uri, values) ?: return -1L
        return ContentUris.parseId(inserted)
    }

    /**
     * True when Instances still shows an active occurrence of [eventId] starting at [begin]. A
     * canceled exception stays in Instances with `STATUS_CANCELED`, so a row alone is not enough.
     */
    fun activeInstanceExists(context: Context, eventId: Long, begin: Long): Boolean {
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
            .appendPath(begin.toString())
            .appendPath((begin + 1).toString())
            .build()
        val projection = arrayOf(
            CalendarContract.Instances._ID,
            CalendarContract.Instances.STATUS,
        )
        return context.contentResolver.query(
            uri,
            projection,
            "${CalendarContract.Instances.EVENT_ID} = ? AND ${CalendarContract.Instances.BEGIN} = ?",
            arrayOf(eventId.toString(), begin.toString()),
            null,
        )?.use { cursor ->
            val statusColumn = cursor.getColumnIndexOrThrow(CalendarContract.Instances.STATUS)
            var active = false
            while (cursor.moveToNext()) {
                if (CalendarWrites.instanceActive(cursor.getInt(statusColumn))) {
                    active = true
                    break
                }
            }
            active
        } ?: false
    }

    private fun textAt(cursor: Cursor, column: Int): String =
        if (column < 0 || cursor.isNull(column)) "" else cursor.getString(column).orEmpty()

    private fun longAt(cursor: Cursor, column: Int): Long =
        if (column < 0 || cursor.isNull(column)) 0L else cursor.getLong(column)

    private fun intAt(cursor: Cursor, column: Int): Int =
        if (column < 0 || cursor.isNull(column)) 0 else cursor.getInt(column)

    /**
     * An RFC2445 duration such as `P1D` or `PT1H`, as millis. The provider only stores this on a
     * recurring series, where the snapshot still needs a concrete end for a restore.
     */
    private fun durationMillis(raw: String): Long {
        val text = raw.trim().uppercase()
        if (text.isEmpty() || !text.startsWith("P")) return 0L
        val body = text.removePrefix("P")
        val (datePart, timePart) = if ("T" in body) {
            body.substringBefore("T") to body.substringAfter("T")
        } else {
            body to ""
        }
        var total = 0L
        var number = StringBuilder()
        for (char in datePart + "T" + timePart) {
            if (char.isDigit()) {
                number.append(char)
                continue
            }
            val value = number.toString().toLongOrNull() ?: 0L
            number = StringBuilder()
            total += when (char) {
                'W' -> value * 7 * 24 * 60 * 60 * 1000
                'D' -> value * 24 * 60 * 60 * 1000
                'H' -> value * 60 * 60 * 1000
                'M' -> value * 60 * 1000
                'S' -> value * 1000
                else -> 0L
            }
        }
        return total
    }
}
