package dev.jude.assistant.actions

import dev.jude.assistant.conversation.DetailFact
import dev.jude.contracts.DeleteEventArgs
import dev.jude.contracts.ToolArgs
import dev.jude.contracts.UpdateEventArgs
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale


/**
 * Allow / Cancel sheets for calendar writes, kept beside [ActionCopy] so the label tables and the
 * calendar-specific form stay in separate files.
 */
internal object CalendarCopy {

    private const val KIND = "Calendar"

    fun confirmation(action: PhoneAction, payload: ToolArgs?): ConfirmationRequest =
        if (action == PhoneAction.UPDATE_EVENT) update(payload) else delete(payload)

    private fun update(payload: ToolArgs?): ConfirmationRequest {
        val typed = payload as? UpdateEventArgs ?: UpdateEventArgs()
        val rows = buildList {
            add("Event" to typed.title.orEmpty())
            add("New start" to typed.start.orEmpty())
            add("New end" to typed.end.orEmpty())
            typed.durationMinutes?.let { add("Duration" to "$it minutes") }
            add("New place" to typed.location.orEmpty())
            add("New notes" to typed.description.orEmpty())
            if (typed.title.isNullOrBlank()) add("Event id" to "#${typed.id}")
        }
        return ConfirmationRequest(
            title = "Change a calendar event",
            summary = "The event is changed on this phone's calendar for every occurrence.",
            kind = KIND,
            fields = rows.mapNotNull { (label, value) ->
                val text = value.trim()
                if (text.isEmpty()) null else DetailFact(label, text)
            },
            allowLabel = "Save",
        )
    }

    private fun delete(payload: ToolArgs?): ConfirmationRequest {
        val typed = payload as? DeleteEventArgs ?: DeleteEventArgs()
        val name = typed.title.trim()
        val single = typed.scope.trim().equals("single", ignoreCase = true)
        val occurrence = (typed.instanceStart ?: 0L).takeIf { it > 0L }
        val occurrenceText = occurrence?.let {
            SimpleDateFormat("EEE d MMM HH:mm", Locale.getDefault()).format(Date(it))
        }.orEmpty()
        return ConfirmationRequest(
            title = if (name.isEmpty()) {
                "Delete a calendar event"
            } else {
                "Delete \"${ActionCopy.clip(name, 44)}\""
            },
            summary = if (single) {
                "Only one occurrence is removed; other occurrences stay."
            } else {
                "The event is removed from this phone's calendar."
            },
            kind = KIND,
            fields = fields(
                "Event" to name,
                "Event id" to if (typed.id > 0L) "#${typed.id}" else "",
                "Scope" to if (single) "One occurrence only" else "Whole event",
                "Occurrence" to occurrenceText,
            ),
            note = if (single) {
                "One occurrence is removed; undo_event_delete cannot put it back."
            } else {
                "Delete is reversible for 24 hours: undo_event_delete puts it back."
            },
            allowLabel = "Delete",
        )
    }

    /** Drops blank pairs so the sheet never shows an empty row. */
    private fun fields(vararg pairs: Pair<String, String?>): List<DetailFact> =
        pairs.mapNotNull { (label, value) ->
            val text = value?.trim().orEmpty()
            if (text.isEmpty()) null else DetailFact(label, text)
        }
}
