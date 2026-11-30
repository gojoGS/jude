package dev.jude.assistant.actions

import android.os.Handler
import android.os.Looper
import dev.jude.assistant.conversation.ActionDetail
import dev.jude.assistant.conversation.DetailFact
import dev.jude.assistant.diagnostics.EventLog
import dev.jude.contracts.AlarmResult
import dev.jude.contracts.AutomationChangeResult
import dev.jude.contracts.CalendarWriteResult
import dev.jude.contracts.CallContactArgs
import dev.jude.contracts.CallResult
import dev.jude.contracts.CancelReminderArgs
import dev.jude.contracts.ConfirmationResult
import dev.jude.contracts.ControlTorchArgs
import dev.jude.contracts.DeleteEventArgs
import dev.jude.contracts.DndResult
import dev.jude.contracts.MapsResult
import dev.jude.contracts.MediaControlResult
import dev.jude.contracts.OpenAppArgs
import dev.jude.contracts.OpenAppResult
import dev.jude.contracts.OpenUrlArgs
import dev.jude.contracts.ReminderChangeResult
import dev.jude.contracts.ReplyNotificationArgs
import dev.jude.contracts.ReplyNotificationResult
import dev.jude.contracts.SetAlarmArgs
import dev.jude.contracts.SetDndArgs
import dev.jude.contracts.SetTimerArgs
import dev.jude.contracts.SetVolumeArgs
import dev.jude.contracts.SpotifyPlaybackResult
import dev.jude.contracts.SpotifySearchResult
import dev.jude.contracts.TimerResult
import dev.jude.contracts.ToolArgs
import dev.jude.contracts.ToolResult
import dev.jude.contracts.TorchResult
import dev.jude.contracts.UpdateEventArgs
import dev.jude.contracts.VolumeResult
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.serialization.json.JsonObject


/** One executed phone action, emitted at execution time so the transcript can update immediately. */
data class ActionEvent(
    val tool: String,
    val ok: Boolean,
    val message: String,
    val data: JsonObject? = null,
)

/**
 * A compact transcript chip: mutating actions get one, pure reads stay quiet.
 * [detail] is revealed when the badge is tapped, so an approval can show its structured request.
 */
data class ActionChip(
    val text: String,
    val ok: Boolean,
    val detail: ActionDetail? = null,
    /** Set when tapping the chip opens this earlier conversation instead of expanding detail. */
    val conversationId: String? = null,
)

/**
 * Process-local action bus. The bridge service produces events and each visible screen registers
 * itself, so events fan out through [ActionEventBus] instead of overwriting one slot. The object
 * stays a singleton because there is exactly one bridge service and one conversation screen per
 * process and the app has no DI container; [ActionEventBus] is the testable part.
 *
 * Actions executed while no screen is listening are still in [EventLog] history.
 */
object ActionEvents : ActionEventSink {
    private val main = Handler(Looper.getMainLooper())
    private val bus = ActionEventBus { failure ->
        EventLog.add("Action listener failed: ${failure.javaClass.simpleName}: ${failure.message}")
    }

    fun addListener(listener: (ActionEvent) -> Unit) {
        bus.add(listener)
    }

    fun removeListener(listener: (ActionEvent) -> Unit) {
        bus.remove(listener)
    }

    /** Posts to the main thread: every registered listener runs there, in emission order. */
    override fun emit(event: ActionEvent) {
        main.post { bus.dispatch(event) }
    }
}

/** Human wording for action results and confirmations. No raw tool names in UI. */
object ActionCopy {

    /** Category line shown above a calendar sheet, matching the Google tools' wording. */
    private const val CALENDAR_KIND = "Calendar"


    fun label(tool: String): String = PhoneAction.fromId(tool)?.chipLabel ?: "Action"

    /**
     * Chip for a conversation the agent recalled with `conversation_search`. It carries the target
     * id so the transcript can open that thread on tap; the snippet stays in the reply text.
     */
    fun recallChip(conversationId: String, title: String, updatedAt: Long): ActionChip {
        val name = clip(title.ifBlank { "Earlier conversation" }, 44)
        val date = if (updatedAt > 0L) {
            " \u00b7 " + SimpleDateFormat("d MMM", Locale.getDefault()).format(Date(updatedAt))
        } else {
            ""
        }
        return ActionChip("From \u201c$name\u201d$date", ok = true, conversationId = conversationId)
    }

    /** Transcript chip text, or null when a successful pure read adds no value. */
    fun chip(event: ActionEvent): ActionChip? {
        if (!event.ok) {
            return ActionChip("${label(event.tool)} failed · ${clip(event.message)}", ok = false)
        }
        val action = PhoneAction.fromId(event.tool) ?: return null
        if (action.readOnly) return null
        val payload = ToolPayloads.result(event.tool, event.data)
        if (action == PhoneAction.REQUEST_CONFIRMATION) {
            return confirmationChip(payload as? ConfirmationResult)
        }
        val text = when (action) {
            PhoneAction.SET_TIMER, PhoneAction.SET_ALARM -> timeChip(action, payload)
            PhoneAction.REMINDER_ADD,
            PhoneAction.REMINDER_UPDATE,
            PhoneAction.REMINDER_DONE,
            -> reminderChip(action, payload)
            PhoneAction.CONTROL_TORCH, PhoneAction.SET_VOLUME, PhoneAction.SET_DND ->
                deviceChip(action, payload)
            PhoneAction.OPEN_APP,
            PhoneAction.OPEN_URL,
            PhoneAction.OPEN_MAPS,
            PhoneAction.TAKE_PHOTO,
            PhoneAction.SCREENSHOT,
            -> openChip(action, payload)
            PhoneAction.MEDIA_CONTROL,
            PhoneAction.SPOTIFY_SEARCH,
            PhoneAction.SPOTIFY_PLAY,
            PhoneAction.SPOTIFY_PAUSE,
            PhoneAction.SPOTIFY_NEXT,
            PhoneAction.SPOTIFY_PREVIOUS,
            PhoneAction.SPOTIFY_OPEN,
            PhoneAction.REPLY_NOTIFICATION,
            -> mediaChip(action, payload)
            PhoneAction.AUTOMATION_CREATE,
            PhoneAction.AUTOMATION_UPDATE,
            PhoneAction.AUTOMATION_PAUSE,
            PhoneAction.AUTOMATION_DELETE,
            -> automationEntryChip(action, payload)
            PhoneAction.CREATE_EVENT,
            PhoneAction.UPDATE_EVENT,
            PhoneAction.DELETE_EVENT,
            PhoneAction.UNDO_EVENT_DELETE,
            -> calendarEntryChip(action, payload)
            else -> simpleChip(action, payload)
        } ?: return null
        return ActionChip(text, ok = true)
    }

    private fun timeChip(action: PhoneAction, payload: ToolResult?): String =
        if (action == PhoneAction.SET_TIMER) {
            timeLabel("Timer set", (payload as? TimerResult)?.triggerAt ?: 0L)
        } else {
            timeLabel("Alarm set", (payload as? AlarmResult)?.triggerAt ?: 0L)
        }

    private fun reminderChip(action: PhoneAction, payload: ToolResult?): String {
        val change = payload as? ReminderChangeResult
        return when (action) {
            PhoneAction.REMINDER_ADD ->
                "Reminder added" + if (!change?.at.isNullOrBlank()) " · ${change.at}" else ""
            PhoneAction.REMINDER_UPDATE ->
                "Reminder updated" + if (!change?.at.isNullOrBlank()) " · ${change.at}" else ""
            else -> when {
                change == null -> "Reminder updated"
                change.done -> "Reminder done"
                else -> "Reminder reopened"
            }
        }
    }

    private fun deviceChip(action: PhoneAction, payload: ToolResult?): String = when (action) {
        PhoneAction.CONTROL_TORCH ->
            if ((payload as? TorchResult)?.on == true) "Flashlight on" else "Flashlight off"
        PhoneAction.SET_VOLUME -> {
            val volume = payload as? VolumeResult
            val stream = volume?.stream.orEmpty()
            val percent = volume?.actualPercent ?: -1
            val prefix = stream.replaceFirstChar { it.uppercase(Locale.US) }
            if (percent >= 0 && prefix.isNotEmpty()) "$prefix volume · $percent%" else "Volume changed"
        }
        else -> when ((payload as? DndResult)?.actual.orEmpty()) {
            "off" -> "Do Not Disturb off"
            "priority" -> "DND · priority only"
            "alarms" -> "DND · alarms only"
            "none" -> "DND · total silence"
            else -> "Do Not Disturb changed"
        }
    }

    private fun openChip(action: PhoneAction, payload: ToolResult?): String = when (action) {
        PhoneAction.OPEN_APP -> (payload as? OpenAppResult)?.label.orEmpty().let {
            if (it.isEmpty()) "App opened" else "Opened $it"
        }
        PhoneAction.OPEN_URL -> "Link opened"
        PhoneAction.OPEN_MAPS -> if ((payload as? MapsResult)?.navigate == true) {
            "Navigation started"
        } else {
            "Maps opened"
        }
        PhoneAction.TAKE_PHOTO -> "Camera opening"
        else -> "Screen capture requested"
    }

    private fun mediaChip(action: PhoneAction, payload: ToolResult?): String = when (action) {
        PhoneAction.MEDIA_CONTROL -> mediaVerb((payload as? MediaControlResult)?.action.orEmpty())
        PhoneAction.SPOTIFY_SEARCH -> spotifySearchChip(payload as? SpotifySearchResult)
        PhoneAction.SPOTIFY_PLAY -> spotifyPlayChip(payload as? SpotifyPlaybackResult)
        PhoneAction.SPOTIFY_PAUSE -> "Spotify paused"
        PhoneAction.SPOTIFY_NEXT -> "Next track"
        PhoneAction.SPOTIFY_PREVIOUS -> "Previous track"
        PhoneAction.SPOTIFY_OPEN -> "Spotify opened"
        else -> (payload as? ReplyNotificationResult)?.app.orEmpty().let {
            if (it.isEmpty()) "Reply sent" else "Reply sent · $it"
        }
    }

    private fun mediaVerb(verb: String): String = when (verb) {
        "play" -> "Media playing"
        "pause" -> "Media paused"
        "next" -> "Next track"
        "previous" -> "Previous track"
        "stop" -> "Media stopped"
        else -> "Media changed"
    }

    private fun spotifySearchChip(search: SpotifySearchResult?): String =
        if (search?.opened == true) {
            "Spotify search opened"
        } else {
            val count = search?.count ?: 0
            "Spotify · $count result${if (count == 1) "" else "s"}"
        }

    private fun spotifyPlayChip(playback: SpotifyPlaybackResult?): String {
        val track = playback?.track.orEmpty()
        return if (track.isEmpty()) "Spotify playing" else "Spotify · $track"
    }

    private fun automationEntryChip(action: PhoneAction, payload: ToolResult?): String = when (action) {
        PhoneAction.AUTOMATION_PAUSE -> {
            val enabled = (payload as? AutomationChangeResult)?.enabled == true
            automationChip(if (enabled) "Automation resumed" else "Automation paused", payload)
        }
        PhoneAction.AUTOMATION_UPDATE -> automationChip("Automation updated", payload)
        PhoneAction.AUTOMATION_DELETE -> automationChip("Automation deleted", payload)
        else -> automationChip("Automation added", payload)
    }

    private fun calendarEntryChip(action: PhoneAction, payload: ToolResult?): String = when (action) {
        PhoneAction.CREATE_EVENT -> calendarChip("Event added", payload)
        PhoneAction.UPDATE_EVENT -> calendarChip("Event changed", payload)
        PhoneAction.DELETE_EVENT -> calendarChip("Event deleted", payload)
        else -> calendarChip("Event restored", payload)
    }

    private fun simpleChip(action: PhoneAction, payload: ToolResult?): String? = when (action) {
        PhoneAction.CALL_CONTACT -> (payload as? CallResult)?.name.orEmpty().let {
            if (it.isEmpty()) "Call started" else "Calling $it"
        }
        PhoneAction.CANCEL_REMINDER -> "Reminder cancelled"
        PhoneAction.DISMISS_NOTIFICATION -> "Notification dismissed"
        PhoneAction.COMPOSE_SMS -> "Message ready"
        PhoneAction.COMPOSE_EMAIL -> "Email ready"
        else -> null
    }

    /** A create/update/pause/delete chip names the automation it touched. */
    private fun automationChip(prefix: String, payload: ToolResult?): String {
        val title = (payload as? AutomationChangeResult)?.title.orEmpty().trim()
        return if (title.isEmpty()) prefix else "$prefix · ${clip(title, 44)}"
    }

    /** A calendar write chip keeps the verb and then names the event it touched. */
    private fun calendarChip(prefix: String, payload: ToolResult?): String {
        val change = payload as? CalendarWriteResult ?: return prefix
        val title = change.title.trim()
        return if (title.isEmpty()) prefix else "$prefix · ${clip(title, 44)}"
    }

    /**
     * Approval badges keep the summary in the collapsed state and the structured request behind
     * a tap, because "Allowed" alone says nothing about what the user actually approved.
     */
    private fun confirmationChip(payload: ConfirmationResult?): ActionChip {
        val allowed = payload?.allowed == true
        val title = payload?.title.orEmpty().trim()
        val status = if (allowed) "Allowed" else "Declined"
        val text = if (title.isEmpty()) status else "$status · ${clip(title, 44)}"
        val fields = payload?.fields.orEmpty().mapNotNull { field ->
            val label = field.label.trim()
            val value = field.value.trim()
            if (label.isEmpty() || value.isEmpty()) null else DetailFact(label, value)
        }
        val note = buildList {
            if (!allowed) add("You declined this action, so nothing was run.")
            val caution = payload?.note.orEmpty().trim()
            if (caution.isNotEmpty()) add(caution)
        }.joinToString(" ")
        val detail = ActionDetail(
            kind = payload?.kind.orEmpty().trim(),
            summary = payload?.message.orEmpty().trim(),
            fields = fields,
            note = note,
        )
        return ActionChip(text, allowed, detail.takeIf { !it.isEmpty() })
    }

    /**
     * Structured content for the Allow / Cancel sheet before a `confirm: true` tool runs. Each
     * fact becomes its own row, so the user reads a form instead of a sentence.
     */
    fun confirmation(tool: String, args: JsonObject): ConfirmationRequest {
        val kind = "Phone action"
        val action = PhoneAction.fromId(tool)
        val payload = ToolPayloads.args(tool, args)
        return when (action) {
            PhoneAction.SET_TIMER,
            PhoneAction.SET_ALARM,
            PhoneAction.CONTROL_TORCH,
            PhoneAction.SET_VOLUME,
            PhoneAction.SET_DND,
            -> deviceConfirmation(action, payload, kind)
            PhoneAction.OPEN_APP,
            PhoneAction.OPEN_URL,
            PhoneAction.CANCEL_REMINDER,
            PhoneAction.REPLY_NOTIFICATION,
            PhoneAction.CALL_CONTACT,
            -> taskConfirmation(action, payload, kind)
            PhoneAction.UPDATE_EVENT, PhoneAction.DELETE_EVENT ->
                calendarConfirmation(action, payload)
            else -> ConfirmationRequest(title = label(tool), kind = kind)
        }
    }

    private fun deviceConfirmation(
        action: PhoneAction,
        payload: ToolArgs?,
        kind: String,
    ): ConfirmationRequest = when (action) {
        PhoneAction.SET_TIMER -> {
            val typed = payload as? SetTimerArgs ?: SetTimerArgs()
            val seconds = typed.seconds
            ConfirmationRequest(
                title = "Set a timer",
                summary = "The timer starts counting down as soon as you allow it.",
                kind = kind,
                fields = fields(
                    "Duration" to if (seconds > 0) duration(seconds.toLong()) else "",
                    "Label" to typed.label,
                ),
                allowLabel = "Start timer",
            )
        }
        PhoneAction.SET_ALARM -> {
            val typed = payload as? SetAlarmArgs ?: SetAlarmArgs()
            val hour = typed.hour
            val minute = typed.minute
            val time = if (hour in 0..23 && minute in 0..59) {
                String.format(Locale.US, "%02d:%02d", hour, minute)
            } else {
                ""
            }
            ConfirmationRequest(
                title = "Set an alarm",
                summary = "Android rings the alarm at this time.",
                kind = kind,
                fields = fields(
                    "Time" to time,
                    "Days" to alarmDays(typed.days),
                ),
                allowLabel = "Set alarm",
            )
        }
        PhoneAction.CONTROL_TORCH -> {
            val on = (payload as? ControlTorchArgs)?.on == true
            ConfirmationRequest(
                title = if (on) "Turn on the flashlight" else "Turn off the flashlight",
                summary = if (on) {
                    "The light stays on until you turn it off."
                } else {
                    "The flashlight turns off."
                },
                kind = kind,
                fields = fields("Light" to if (on) "On" else "Off"),
                allowLabel = if (on) "Turn on" else "Turn off",
            )
        }
        PhoneAction.SET_VOLUME -> {
            val typed = payload as? SetVolumeArgs ?: SetVolumeArgs()
            val stream = typed.stream.trim()
            val percent = typed.percent
            ConfirmationRequest(
                title = "Change the volume",
                kind = kind,
                fields = fields(
                    "Stream" to stream.replaceFirstChar { it.uppercase(Locale.US) },
                    "Level" to if (percent in 0..100) "$percent%" else "",
                ),
                allowLabel = "Set volume",
            )
        }
        else -> {
            val mode = (payload as? SetDndArgs)?.mode.orEmpty().lowercase(Locale.US)
            ConfirmationRequest(
                title = "Change Do Not Disturb",
                summary = dndSummary(mode),
                kind = kind,
                fields = fields("Mode" to dndLabel(mode)),
                allowLabel = if (mode == "off") "Turn off" else "Turn on",
            )
        }
    }

    private fun dndSummary(mode: String): String = when (mode) {
        "off" -> "Do Not Disturb turns off, so notifications can sound again."
        "priority" -> "Only priority notifications will be allowed through."
        "alarms" -> "Only alarms will be allowed through."
        "none" -> "All notifications and calls will be silenced until it is turned off."
        else -> ""
    }

    private fun dndLabel(mode: String): String = when (mode) {
        "off" -> "Off"
        "priority" -> "Priority notifications only"
        "alarms" -> "Alarms only"
        "none" -> "Total silence"
        else -> ""
    }

    private fun taskConfirmation(
        action: PhoneAction,
        payload: ToolArgs?,
        kind: String,
    ): ConfirmationRequest = when (action) {
        PhoneAction.OPEN_APP -> ConfirmationRequest(
            title = "Open an app",
            summary = "The app opens on this phone.",
            kind = kind,
            fields = fields("App" to (payload as? OpenAppArgs)?.name),
            allowLabel = "Open app",
        )
        PhoneAction.OPEN_URL -> ConfirmationRequest(
            title = "Open a link",
            summary = "The link opens in your browser.",
            kind = kind,
            fields = fields("Link" to (payload as? OpenUrlArgs)?.url),
            allowLabel = "Open link",
        )
        PhoneAction.CANCEL_REMINDER -> {
            val id = (payload as? CancelReminderArgs)?.id ?: -1L
            ConfirmationRequest(
                title = "Cancel a reminder",
                summary = "The reminder is removed from this phone.",
                kind = kind,
                fields = fields("Reminder" to if (id > 0) "#$id" else ""),
                allowLabel = "Remove",
            )
        }
        PhoneAction.REPLY_NOTIFICATION -> {
            val typed = payload as? ReplyNotificationArgs ?: ReplyNotificationArgs()
            ConfirmationRequest(
                title = "Send a quick reply",
                summary = "The reply goes through the notification's own reply action.",
                kind = "Message",
                fields = fields("Message" to typed.text),
                allowLabel = "Send reply",
            )
        }
        else -> {
            val typed = payload as? CallContactArgs ?: CallContactArgs()
            val name = typed.name.trim()
            val number = typed.number.trim()
            val who = name.ifEmpty { number }
            ConfirmationRequest(
                title = if (who.isEmpty()) "Place a call" else "Call $who",
                summary = "The call starts from this phone when you allow it.",
                kind = kind,
                fields = fields(
                    "Contact" to name,
                    "Number" to number,
                ),
                allowLabel = "Call",
            )
        }
    }

    private fun calendarConfirmation(action: PhoneAction, payload: ToolArgs?): ConfirmationRequest =
        if (action == PhoneAction.UPDATE_EVENT) {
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
            ConfirmationRequest(
                title = "Change a calendar event",
                summary = "The event is changed on this phone's calendar for every occurrence.",
                kind = CALENDAR_KIND,
                fields = rows.mapNotNull { (label, value) ->
                    val text = value.trim()
                    if (text.isEmpty()) null else DetailFact(label, text)
                },
                allowLabel = "Save",
            )
        } else {
            val typed = payload as? DeleteEventArgs ?: DeleteEventArgs()
            val name = typed.title.trim()
            ConfirmationRequest(
                title = if (name.isEmpty()) "Delete a calendar event" else "Delete \"${clip(name, 44)}\"",
                summary = "The event is removed from this phone's calendar.",
                kind = CALENDAR_KIND,
                fields = fields(
                    "Event" to name,
                    "Event id" to if (typed.id > 0L) "#${typed.id}" else "",
                ),
                note = "Delete is reversible for 24 hours: undo_event_delete puts it back.",
                allowLabel = "Delete",
            )
        }


    /** Drops blank pairs so the sheet never shows an empty row. */
    private fun fields(vararg pairs: Pair<String, String?>): List<DetailFact> =
        pairs.mapNotNull { (label, value) ->
            val text = value?.trim().orEmpty()
            if (text.isEmpty()) null else DetailFact(label, text)
        }

    private fun alarmDays(days: List<Int>): String {
        val valid = days.filter { it in 1..7 }.distinct()
        if (valid.isEmpty()) return "One time"
        if (valid.size == 7) return "Every day"
        val names = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
        return valid.sorted().joinToString(", ") { names[it - 1] }
    }

    private fun timeLabel(prefix: String, triggerAt: Long): String {
        if (triggerAt <= 0L) return prefix
        val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(triggerAt))
        return "$prefix · $time"
    }

    private fun duration(seconds: Long): String {
        val hours = seconds / 3600
        val minutes = (seconds % 3600) / 60
        val secs = seconds % 60
        return when {
            hours > 0 -> "${hours}h ${minutes}m"
            minutes > 0 -> "${minutes}m" + if (secs > 0) " ${secs}s" else ""
            else -> "${secs}s"
        }
    }

    internal fun clip(message: String, limit: Int = 48): String {
        val line = message.lineSequence().firstOrNull()?.trim().orEmpty().trimEnd('.')
        return if (line.length <= limit) line else line.take(limit - 1).trimEnd() + "…"
    }
}
