package dev.jude.assistant.calendar

import android.content.Context
import dev.jude.assistant.actions.ActionCopy
import dev.jude.assistant.actions.ActionResult
import dev.jude.assistant.diagnostics.EventLog
import dev.jude.assistant.platform.CapabilityState
import dev.jude.contracts.CalendarEventItem
import dev.jude.contracts.CalendarEventsArgs
import dev.jude.contracts.CalendarEventsResult
import dev.jude.contracts.CalendarWriteResult
import dev.jude.contracts.CreateEventArgs
import dev.jude.contracts.DeleteEventArgs
import dev.jude.contracts.UndoEventDeleteArgs
import dev.jude.contracts.UpdateEventArgs
import java.time.ZoneId


/**
 * Reads and writes the phone's own calendar provider through [CalendarReader] and [CalendarWriter].
 * The bridge already runs actions on its worker thread, so these blocking provider calls never
 * touch the main thread.
 *
 * Reads need only `READ_CALENDAR`. Writes need `WRITE_CALENDAR` as well and say so instead of
 * failing silently; the rules live in [CalendarWrites] so they are testable off-device.
 */
class CalendarActions(context: Context) {

    private val context = context.applicationContext

    // The calendar provider throws vendor-specific runtime exceptions; one mapping covers them.
    @Suppress("TooGenericExceptionCaught")
    fun calendarEvents(args: CalendarEventsArgs): ActionResult {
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
            return ActionResult(false, calendarAccessHint)
        }
        val (calendars, rows) = try {
            CalendarReader.calendarCount(context) to
                CalendarReader.events(context, request.start, request.end)
        } catch (e: Exception) {
            return calendarReadFailure(e)
        }

        val windowText = "${CalendarEvents.windowLabel(request.start, zone)} to " +
            CalendarEvents.windowLabel(request.end, zone)
        val base = CalendarEventsResult(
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

    // ------------------------------------------------------------------ writes

    /** Creates one event on the target calendar; no confirmation sheet, but the write grant is. */
    fun createEvent(args: CreateEventArgs): ActionResult {
        val zone = ZoneId.systemDefault()
        val blocked = writeBlockedReason()
        if (blocked != null) return ActionResult(false, blocked)
        val draft = when (val parsed = CalendarWrites.create(args, zone)) {
            is CalendarWrites.DraftResult.Invalid -> return ActionResult(false, parsed.message)
            is CalendarWrites.DraftResult.Ok -> parsed.draft
        }
        val target = when (val choice = chooseCalendar(draft.calendarId, draft.calendarName)) {
            is CalendarActionsChoice.Invalid -> return ActionResult(false, choice.message)
            is CalendarActionsChoice.Ok -> choice.option
        }
        val eventId = when (val write = providerWrite { CalendarWriter.insert(context, draft, target.id, zone) }) {
            is ProviderWrite.Failed -> return write.result
            is ProviderWrite.Ok -> write.value
        }
        if (eventId <= 0L) {
            return ActionResult(false, "The calendar provider did not create the event. Nothing was added.")
        }
        val note = attendeeNote(eventId, draft)
        val whenText = whenText(draft.begin, draft.end, draft.allDay, zone)
        EventLog.add("Calendar event created #$eventId \"${draft.title}\" on ${target.name} ($whenText)")
        val data = writeData(
            action = CalendarWrites.ACTION_CREATED,
            eventId = eventId,
            title = draft.title,
            begin = draft.begin,
            end = draft.end,
            allDay = draft.allDay,
            calendar = target.name,
            calendarId = target.id,
            note = note,
        )
        return ActionResult(
            true,
            "Added \"${draft.title}\" to ${target.name}: $whenText." + if (note.isEmpty()) "" else " $note",
            data,
        )
    }

    /**
     * Stores one attendee row per email after the event exists; a refused row is logged, not fatal.
     */
    private fun attendeeNote(eventId: Long, draft: CalendarWrites.Draft): String {
        val invitees = draft.attendees.filter { it.hasEmail }
        val report = if (invitees.isEmpty()) {
            AttendeeWriteReport()
        } else {
            when (
                val write = providerWrite {
                    CalendarWriter.insertAttendees(context, eventId, invitees)
                }
            ) {
                is ProviderWrite.Ok -> write.value
                is ProviderWrite.Failed -> {
                    EventLog.add(
                        "Calendar attendee rows failed for #$eventId: ${write.result.message}",
                    )
                    AttendeeWriteReport(failed = invitees)
                }
            }
        }
        if (report.failed.isNotEmpty()) {
            val rejected = report.failed.joinToString(", ") { it.label }
            EventLog.add("Calendar attendee rows rejected for #$eventId: $rejected")
        }
        return CalendarAttendees.note(
            stored = report.stored,
            failed = report.failed,
            nameOnly = CalendarAttendees.nameOnly(draft.attendees),
        )
    }

    /** Changes only the fields the caller sent, after the phone's own confirmation sheet. */
    fun updateEvent(args: UpdateEventArgs): ActionResult {
        val zone = ZoneId.systemDefault()
        if (args.id <= 0L) {
            return ActionResult(false, "An event id is required. Use calendar_events to find it.")
        }
        val blocked = writeBlockedReason()
        if (blocked != null) return ActionResult(false, blocked)
        val current = when (val read = providerWrite { CalendarWriter.snapshot(context, args.id) }) {
            is ProviderWrite.Failed -> return read.result
            is ProviderWrite.Ok -> read.value
        } ?: return ActionResult(
            false,
            "No event with id ${args.id} is on this phone. List events with calendar_events first.",
        )
        val changes = when (val validated = CalendarWrites.update(args, current, zone)) {
            is CalendarWrites.UpdateResult.Ok -> validated.changes
            is CalendarWrites.UpdateResult.Rejected -> return ActionResult(false, validated.message)
        }
        val values = CalendarWriter.updateValues(changes)
        val updated = when (
            val write = providerWrite { CalendarWriter.update(context, args.id, values) }
        ) {
            is ProviderWrite.Failed -> return write.result
            is ProviderWrite.Ok -> write.value
        }
        if (updated <= 0) {
            return ActionResult(
                false,
                "The calendar provider did not change event ${args.id}. It may be read-only, or it may " +
                    "already be gone. Nothing was changed.",
            )
        }
        val title = changes.title ?: current.title
        val begin = changes.begin ?: current.begin
        val end = changes.end ?: current.end
        val calendarName = calendarName(current.calendarId)
        val fields = changedFields(changes)
        val whenText = whenText(begin, end, current.allDay, zone)
        EventLog.add(
            "Calendar event updated #${args.id} \"$title\" on $calendarName " +
                "(changed: ${fields.joinToString(", ")})",
        )
        val data = writeData(
            action = CalendarWrites.ACTION_UPDATED,
            eventId = args.id,
            title = title,
            begin = begin,
            end = end,
            allDay = current.allDay,
            calendar = calendarName,
            calendarId = current.calendarId,
        )
        return ActionResult(
            true,
            "Changed \"$title\" on $calendarName: $whenText. Changed: ${fields.joinToString(", ")}.",
            data,
        )
    }

    /**
     * Deletes one event after the phone's confirmation sheet. A whole-event delete keeps its
     * snapshot for `undo_event_delete`; a single occurrence writes a canceled exception and says
     * plainly that it cannot be undone.
     */
    fun deleteEvent(args: DeleteEventArgs): ActionResult {
        val zone = ZoneId.systemDefault()
        if (args.id <= 0L) {
            return ActionResult(false, "An event id is required. Use calendar_events to find it.")
        }
        val blocked = writeBlockedReason()
        if (blocked != null) return ActionResult(false, blocked)
        val current = when (val read = providerWrite { CalendarWriter.snapshot(context, args.id) }) {
            is ProviderWrite.Failed -> return read.result
            is ProviderWrite.Ok -> read.value
        } ?: return ActionResult(
            false,
            "No event with id ${args.id} is on this phone. List events with calendar_events first.",
        )
        val plan = CalendarWrites.deletePlan(args.scope, current.recurring, args.instanceStart)
        return when (plan) {
            is CalendarWrites.DeletePlan.Refused -> ActionResult(false, plan.message)
            is CalendarWrites.DeletePlan.SingleOccurrence ->
                deleteSingleOccurrence(current, plan.instanceStart, zone)
            is CalendarWrites.DeletePlan.WholeEvent -> deleteWholeEvent(current, args.id, zone)
        }
    }

    /** Removes the event row and keeps the undo record. */
    private fun deleteWholeEvent(
        current: CalendarEventSnapshot,
        eventId: Long,
        zone: ZoneId,
    ): ActionResult {
        val deleted = when (val write = providerWrite { CalendarWriter.delete(context, eventId) }) {
            is ProviderWrite.Failed -> return write.result
            is ProviderWrite.Ok -> write.value
        }
        if (deleted <= 0) {
            return ActionResult(
                false,
                "The calendar provider did not delete event $eventId. It may be read-only, or it may " +
                    "already be gone. Nothing was deleted.",
            )
        }
        val now = System.currentTimeMillis()
        CalendarUndoStore.save(context, current.copy(deletedAt = now))
        val undoUntil = CalendarWrites.undoUntil(now)
        val calendarName = calendarName(current.calendarId)
        val whenText = whenText(current.begin, current.end, current.allDay, zone)
        EventLog.add("Calendar event deleted #$eventId \"${current.title}\" on $calendarName ($whenText)")
        val data = writeData(
            action = CalendarWrites.ACTION_DELETED,
            eventId = eventId,
            title = current.title,
            begin = current.begin,
            end = current.end,
            allDay = current.allDay,
            calendar = calendarName,
            calendarId = current.calendarId,
            undoUntil = undoUntil,
            note = "Undo within 24 hours with undo_event_delete id $eventId.",
        )
        return ActionResult(
            true,
            "Deleted \"${current.title}\" from $calendarName. Undo within 24 hours with " +
                "undo_event_delete id $eventId.",
            data,
        )
    }

    /** Writes one canceled exception, then checks Instances before claiming the occurrence is gone. */
    private fun deleteSingleOccurrence(
        current: CalendarEventSnapshot,
        instanceStart: Long,
        zone: ZoneId,
    ): ActionResult {
        val exists = when (
            val check = providerWrite {
                CalendarWriter.activeInstanceExists(context, current.eventId, instanceStart)
            }
        ) {
            is ProviderWrite.Failed -> return check.result
            is ProviderWrite.Ok -> check.value
        }
        if (!exists) {
            return ActionResult(false, missingOccurrenceMessage(current, instanceStart, zone))
        }
        val exceptionId = when (
            val write = providerWrite {
                CalendarWriter.cancelInstance(context, current, instanceStart, zone)
            }
        ) {
            is ProviderWrite.Failed -> return write.result
            is ProviderWrite.Ok -> write.value
        }
        val stillThere = when (
            val check = providerWrite {
                CalendarWriter.activeInstanceExists(context, current.eventId, instanceStart)
            }
        ) {
            is ProviderWrite.Failed -> true
            is ProviderWrite.Ok -> check.value
        }
        if (exceptionId <= 0L || stillThere) {
            EventLog.add(
                "Calendar occurrence cancel not confirmed #${current.eventId} at " +
                    CalendarEvents.windowLabel(instanceStart, zone),
            )
            return ActionResult(false, CalendarWrites.SINGLE_FAILED_MESSAGE)
        }
        val now = System.currentTimeMillis()
        CalendarUndoStore.save(
            context,
            current.copy(
                deletedAt = now,
                instanceStart = instanceStart,
                singleOccurrence = true,
            ),
        )
        val length = (current.end - current.begin).coerceAtLeast(0L)
        val calendarName = calendarName(current.calendarId)
        val whenText = whenText(instanceStart, instanceStart + length, current.allDay, zone)
        EventLog.add(
            "Calendar occurrence deleted #${current.eventId} \"${current.title}\" on " +
                "$calendarName ($whenText)",
        )
        val data = writeData(
            action = CalendarWrites.ACTION_DELETED,
            eventId = current.eventId,
            title = current.title,
            begin = instanceStart,
            end = instanceStart + length,
            allDay = current.allDay,
            calendar = calendarName,
            calendarId = current.calendarId,
            note = CalendarWrites.SINGLE_UNDO_MESSAGE,
        )
        return ActionResult(
            true,
            "Removed one occurrence of \"${current.title}\" from $calendarName: $whenText. " +
                "The rest of the series is unchanged. ${CalendarWrites.SINGLE_UNDO_MESSAGE}",
            data,
        )
    }

    private fun missingOccurrenceMessage(
        current: CalendarEventSnapshot,
        instanceStart: Long,
        zone: ZoneId,
    ): String =
        "No occurrence of \"${current.title}\" starts at " +
            "${CalendarEvents.windowLabel(instanceStart, zone)}. Read calendar_events again and " +
            "send that occurrence's startAt as instanceStart. Nothing was deleted."

    /** Re-inserts a deleted event from its snapshot; the calendar provider has no trash. */
    fun undoDelete(args: UndoEventDeleteArgs): ActionResult {
        val zone = ZoneId.systemDefault()
        if (args.id <= 0L) {
            return ActionResult(false, "The event id that delete_event returned is required.")
        }
        val blocked = writeBlockedReason()
        if (blocked != null) return ActionResult(false, blocked)
        val now = System.currentTimeMillis()
        val record = CalendarUndoStore.find(context, args.id, now)
            ?: return ActionResult(
                false,
                "No calendar delete to undo for id ${args.id}. It may already be back, or the 24-hour " +
                    "window has passed.",
            )
        val undoBlocked = CalendarWrites.undoProblem(record, now)
        if (undoBlocked != null) return ActionResult(false, undoBlocked)
        val target = when (val choice = chooseCalendar(record.calendarId, "")) {
            is CalendarActionsChoice.Invalid -> return ActionResult(false, choice.message)
            is CalendarActionsChoice.Ok -> choice.option
        }
        val draft = CalendarWrites.restoreDraft(record)
        val eventId = when (
            val write = providerWrite { CalendarWriter.insert(context, draft, target.id, zone) }
        ) {
            is ProviderWrite.Failed -> return write.result
            is ProviderWrite.Ok -> write.value
        }
        if (eventId <= 0L) {
            return ActionResult(false, "The calendar provider did not restore the event. Nothing was added.")
        }
        CalendarUndoStore.forget(context, args.id)
        val whenText = whenText(record.begin, record.end, record.allDay, zone)
        EventLog.add(
            "Calendar event restored #$eventId \"${record.title}\" on ${target.name} " +
                "(was #${args.id})",
        )
        val note = "Restored with new event id $eventId; invitations are not re-sent."
        val data = writeData(
            action = CalendarWrites.ACTION_RESTORED,
            eventId = eventId,
            title = record.title,
            begin = record.begin,
            end = record.end,
            allDay = record.allDay,
            calendar = target.name,
            calendarId = target.id,
            note = note,
        )
        return ActionResult(
            true,
            "Restored \"${record.title}\" on ${target.name}: $whenText. $note",
            data,
        )
    }

    // ------------------------------------------------------------- write helpers

    private sealed interface ProviderWrite<out T> {
        data class Ok<T>(val value: T) : ProviderWrite<T>
        data class Failed(val result: ActionResult) : ProviderWrite<Nothing>
    }

    private sealed interface CalendarActionsChoice {
        data class Ok(val option: CalendarOption) : CalendarActionsChoice
        data class Invalid(val message: String) : CalendarActionsChoice
    }

    // The calendar provider throws vendor-specific runtime exceptions; one mapping covers them.
    @Suppress("TooGenericExceptionCaught")
    private inline fun <T> providerWrite(block: () -> T): ProviderWrite<T> = try {
        ProviderWrite.Ok(block())
    } catch (_: SecurityException) {
        ProviderWrite.Failed(ActionResult(false, calendarAccessHint))
    } catch (e: Exception) {
        ProviderWrite.Failed(ActionResult(false, "Could not change the phone calendar: ${e.message}"))
    }

    private fun chooseCalendar(id: Long?, name: String): CalendarActionsChoice {
        val options = when (val read = providerWrite { CalendarWriter.options(context) }) {
            is ProviderWrite.Failed -> return CalendarActionsChoice.Invalid(read.result.message)
            is ProviderWrite.Ok -> read.value
        }
        return when (val choice = CalendarWrites.chooseCalendar(options, id, name)) {
            is CalendarWrites.CalendarChoice.Invalid -> CalendarActionsChoice.Invalid(choice.message)
            is CalendarWrites.CalendarChoice.Ok -> CalendarActionsChoice.Ok(choice.option)
        }
    }

    private fun calendarName(calendarId: Long): String = runCatching {
        CalendarWriter.options(context).firstOrNull { it.id == calendarId }?.name.orEmpty()
    }.getOrDefault("").ifEmpty { "the phone calendar" }

    /** One mapping for both read failures: a denied grant says how to fix it, anything else names the error. */
    private fun calendarReadFailure(e: Exception): ActionResult =
        if (e is SecurityException) {
            ActionResult(false, calendarAccessHint)
        } else {
            ActionResult(false, "Could not read the phone calendar: ${e.message}")
        }

    private fun writeBlockedReason(): String? = CalendarWrites.writeBlockedReason(
        writeGranted = CapabilityState.calendarWriteGranted(context),
        readGranted = CapabilityState.calendarGranted(context),
    )

    // One parameter per result field; the caller passes what the calendar write returned.
    @Suppress("LongParameterList")
    private fun writeData(
        action: String,
        eventId: Long,
        title: String,
        begin: Long,
        end: Long,
        allDay: Boolean,
        calendar: String,
        calendarId: Long,
        undoUntil: Long? = null,
        note: String = "",
    ): CalendarWriteResult {
        val zone = ZoneId.systemDefault()
        return CalendarWriteResult(
            id = eventId,
            title = title,
            action = action,
            start = CalendarEvents.timeText(begin, allDay, zone),
            end = CalendarEvents.timeText(end, allDay, zone),
            startAt = begin,
            endAt = end,
            allDay = allDay,
            calendar = calendar,
            calendarId = calendarId,
            undoUntil = undoUntil,
            invitesSent = false,
            note = note,
        )
    }

    private fun whenText(begin: Long, end: Long, allDay: Boolean, zone: ZoneId): String =
        if (allDay) {
            "${CalendarEvents.timeText(begin, true, zone)} (all day)"
        } else {
            "${CalendarEvents.windowLabel(begin, zone)} to ${CalendarEvents.windowLabel(end, zone)}"
        }

    private fun changedFields(changes: CalendarWrites.UpdateChanges): List<String> = buildList {
        if (changes.title != null) add("title")
        if (changes.begin != null) add("start")
        if (changes.end != null) add("end")
        if (changes.location != null) add("location")
        if (changes.description != null) add("description")
    }

    // -------------------------------------------------------------- read helpers

    private fun calendarEventData(event: CalendarEvent, zone: ZoneId): CalendarEventItem =
        CalendarEventItem(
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
            id = event.id,
        )

    private val calendarAccessHint =
        "Calendar access is missing. Grant Calendar in Action permissions, then try again."
}
