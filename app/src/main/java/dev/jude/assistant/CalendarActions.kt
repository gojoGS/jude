package dev.jude.assistant

import android.content.Context
import java.time.ZoneId

/**
 * Reads the phone's own calendar provider through [CalendarReader]. The bridge already runs
 * actions on its worker thread, so this blocking provider query never touches the main thread.
 * Read-only: no event is created or changed here.
 */
class CalendarActions(context: Context) {

    private val context = context.applicationContext

    fun calendarEvents(args: CalendarArgsData): ActionResult {
        val zone = ZoneId.systemDefault()
        val request = when (
            val parsed = CalendarEvents.window(
                startArg = args.start,
                endArg = args.end,
                limitArg = args.limit,
                now = System.currentTimeMillis(),
                zone = zone,
            )
        ) {
            is CalendarEvents.WindowResult.Invalid -> return ActionResult(false, parsed.message)
            is CalendarEvents.WindowResult.Ok -> parsed.window
        }
        val query = args.query.trim()
        if (query.length > CalendarEvents.MAX_QUERY_CHARS) {
            return ActionResult(
                false,
                "Calendar search can be at most ${CalendarEvents.MAX_QUERY_CHARS} characters.",
            )
        }
        if (!CapabilityState.calendarGranted(context)) {
            return ActionResult(false, calendarAccessHint())
        }
        val calendars = try {
            CalendarReader.calendarCount(context)
        } catch (e: SecurityException) {
            return ActionResult(false, calendarAccessHint())
        } catch (e: Exception) {
            return ActionResult(false, "Could not read the phone calendar: ${e.message}")
        }
        val rows = try {
            CalendarReader.events(context, request.start, request.end)
        } catch (e: SecurityException) {
            return ActionResult(false, calendarAccessHint())
        } catch (e: Exception) {
            return ActionResult(false, "Could not read the phone calendar: ${e.message}")
        }

        val windowText = "${CalendarEvents.windowLabel(request.start, zone)} to " +
            CalendarEvents.windowLabel(request.end, zone)
        val base = CalendarResultData(
            count = 0,
            matched = 0,
            calendars = calendars,
            timezone = zone.id,
            windowStart = CalendarEvents.isoText(request.start, zone),
            windowEnd = CalendarEvents.isoText(request.end, zone),
            windowStartAt = request.start,
            windowEndAt = request.end,
            truncated = false,
        )

        if (calendars == 0) {
            return ActionResult(
                true,
                "No calendars are set up on this phone, so there is nothing to read. " +
                    "Add an account in the Calendar app.",
                base,
            )
        }

        val selected = CalendarEvents.select(
            rows = rows,
            query = query,
            includeDeclined = args.includeDeclined,
            limit = request.limit,
        )
        val events = selected.events.map { event -> calendarEventData(event, zone) }
        val truncated = selected.truncated || rows.size >= CalendarEvents.MAX_ROWS
        val data = base.copy(
            events = events,
            count = selected.events.size,
            matched = selected.matched,
            truncated = truncated,
        )

        val summary = when {
            selected.events.isEmpty() && query.isNotEmpty() ->
                "No events on the phone calendar match \"${ActionCopy.clip(query, 60)}\" between $windowText."
            selected.events.isEmpty() && request.defaulted ->
                "Nothing on the phone calendar in the next 24 hours."
            selected.events.isEmpty() -> "No events on the phone calendar between $windowText."
            truncated ->
                "Showing ${selected.events.size} of ${selected.matched} events between $windowText."
            else ->
                "You have ${selected.matched} event${if (selected.matched == 1) "" else "s"} between $windowText."
        }
        return ActionResult(true, summary, data)
    }

    private fun calendarEventData(event: CalendarEvent, zone: ZoneId): CalendarEventItemData =
        CalendarEventItemData(
            title = event.title,
            start = CalendarEvents.startText(event, zone),
            end = CalendarEvents.endText(event, zone),
            startAt = event.begin,
            endAt = event.end,
            allDay = event.allDay,
            location = event.location,
            calendar = event.calendar,
            organizer = event.organizer,
            selfStatus = CalendarEvents.statusLabel(event.selfStatus),
        )

    private fun calendarAccessHint(): String =
        "Calendar access is missing. Grant Calendar in Action permissions, then try again."
}
