package dev.jude.assistant.calendar

import android.content.Context
import android.provider.CalendarContract
import dev.jude.assistant.automation.CalendarAutomationEvent

/**
 * Reads the phone's own calendar provider: local calendars and any account the system Calendar
 * app syncs, with no server involved. `CalendarContract.Instances` is queried with an explicit
 * range so recurring events arrive already expanded; events are never read from `Events` directly.
 *
 * This path is read-only: it has no `WRITE_CALENDAR` and never inserts or changes a row. The write
 * tools use [CalendarWriter] instead, so a write grant can never widen a read query.
 *
 * The query is blocking IPC, so it belongs on the bridge worker that runs [DeviceActions], never
 * the main thread. Every cursor is closed with `use`.
 */
object CalendarReader {

    private val projection = arrayOf(
        CalendarContract.Instances.EVENT_ID,
        CalendarContract.Instances.BEGIN,
        CalendarContract.Instances.END,
        CalendarContract.Instances.ALL_DAY,
        CalendarContract.Instances.TITLE,
        CalendarContract.Instances.EVENT_LOCATION,
        CalendarContract.Instances.DESCRIPTION,
        CalendarContract.Instances.CALENDAR_DISPLAY_NAME,
        CalendarContract.Instances.ORGANIZER,
        CalendarContract.Instances.SELF_ATTENDEE_STATUS,
    )

    /**
     * How many calendars the provider has. Zero means no account is set up at all, which is
     * distinct from a granted calendar with an empty window.
     */
    fun calendarCount(context: Context): Int {
        context.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            arrayOf(CalendarContract.Calendars._ID),
            null,
            null,
            null,
        )?.use { cursor ->
            return cursor.count
        }
        return 0
    }

    /** Instances overlapping [start] until [end], bounded by [CalendarEvents.MAX_ROWS]. */
    fun events(context: Context, start: Long, end: Long): List<CalendarEvent> {
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
            .appendPath(start.toString())
            .appendPath(end.toString())
            .build()
        val rows = ArrayList<CalendarEvent>()
        context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(CalendarContract.Instances.EVENT_ID)
            val beginColumn = cursor.getColumnIndexOrThrow(CalendarContract.Instances.BEGIN)
            val endColumn = cursor.getColumnIndexOrThrow(CalendarContract.Instances.END)
            val allDayColumn = cursor.getColumnIndexOrThrow(CalendarContract.Instances.ALL_DAY)
            val titleColumn = cursor.getColumnIndexOrThrow(CalendarContract.Instances.TITLE)
            val locationColumn = cursor.getColumnIndexOrThrow(CalendarContract.Instances.EVENT_LOCATION)
            val descriptionColumn = cursor.getColumnIndexOrThrow(CalendarContract.Instances.DESCRIPTION)
            val calendarColumn = cursor.getColumnIndexOrThrow(CalendarContract.Instances.CALENDAR_DISPLAY_NAME)
            val organizerColumn = cursor.getColumnIndexOrThrow(CalendarContract.Instances.ORGANIZER)
            val statusColumn = cursor.getColumnIndexOrThrow(CalendarContract.Instances.SELF_ATTENDEE_STATUS)
            while (cursor.moveToNext() && rows.size < CalendarEvents.MAX_ROWS) {
                rows.add(
                    CalendarEvent(
                        begin = cursor.getLong(beginColumn),
                        end = cursor.getLong(endColumn),
                        allDay = cursor.getInt(allDayColumn) == 1,
                        title = cursor.getString(titleColumn).orEmpty().trim(),
                        location = cursor.getString(locationColumn).orEmpty().trim(),
                        description = cursor.getString(descriptionColumn).orEmpty(),
                        calendar = cursor.getString(calendarColumn).orEmpty().trim(),
                        organizer = cursor.getString(organizerColumn).orEmpty().trim(),
                        selfStatus = cursor.getInt(statusColumn),
                        id = cursor.getLong(idColumn),
                    ),
                )
            }
        }
        return rows
    }

    /**
     * The rows an automation trigger can fire for: timed, not canceled, on a visible calendar,
     * starting inside [start] until [end], ordered by start. The provider query is the same blocking
     * IPC, so the engine calls this on its calendar worker rather than the main thread.
     */
    fun automationEvents(
        context: Context,
        start: Long,
        end: Long,
    ): List<CalendarAutomationEvent> {
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon()
            .appendPath(start.toString())
            .appendPath(end.toString())
            .build()
        val projection = arrayOf(
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.STATUS,
        )
        // A provider row written without a status is not canceled; only an explicit cancel is
        // dropped. `!= ?` alone would also drop NULL, because SQL three-valued logic is unknown.
        val selection = "${CalendarContract.Instances.VISIBLE} = 1 AND " +
            "(${CalendarContract.Instances.STATUS} IS NULL OR " +
            "${CalendarContract.Instances.STATUS} != ?)"
        val args = arrayOf(CalendarContract.Events.STATUS_CANCELED.toString())
        val order = "${CalendarContract.Instances.BEGIN} ASC"
        val rows = ArrayList<CalendarAutomationEvent>()
        context.contentResolver.query(uri, projection, selection, args, order)?.use { cursor ->
            val beginColumn = cursor.getColumnIndexOrThrow(CalendarContract.Instances.BEGIN)
            val endColumn = cursor.getColumnIndexOrThrow(CalendarContract.Instances.END)
            val allDayColumn = cursor.getColumnIndexOrThrow(CalendarContract.Instances.ALL_DAY)
            val titleColumn = cursor.getColumnIndexOrThrow(CalendarContract.Instances.TITLE)
            val statusColumn = cursor.getColumnIndexOrThrow(CalendarContract.Instances.STATUS)
            while (cursor.moveToNext() && rows.size < CalendarEvents.MAX_ROWS) {
                rows.add(
                    CalendarAutomationEvent(
                        begin = cursor.getLong(beginColumn),
                        end = cursor.getLong(endColumn),
                        allDay = cursor.getInt(allDayColumn) == 1,
                        title = cursor.getString(titleColumn).orEmpty().trim(),
                        canceled = cursor.getInt(statusColumn) ==
                            CalendarContract.Events.STATUS_CANCELED,
                    ),
                )
            }
        }
        return rows
    }
}
