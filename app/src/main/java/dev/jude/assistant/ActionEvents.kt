package dev.jude.assistant

import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One executed phone action, emitted at execution time so the transcript can update immediately. */
data class ActionEvent(
    val tool: String,
    val ok: Boolean,
    val message: String,
    val data: JSONObject? = null,
)

/**
 * A compact transcript chip: mutating actions get one, pure reads stay quiet.
 * [detail] is revealed when the badge is tapped, so an approval can say exactly what it covered.
 */
data class ActionChip(
    val text: String,
    val ok: Boolean,
    val detail: String? = null,
)

/**
 * Process-local action bus. The bridge service and the conversation screen share a process, so a
 * listener is enough; actions executed while the screen is away are still in [EventLog] history.
 */
object ActionEvents {
    private val main = Handler(Looper.getMainLooper())

    @Volatile
    var listener: ((ActionEvent) -> Unit)? = null

    fun emit(event: ActionEvent) {
        main.post { listener?.invoke(event) }
    }
}

/** Human wording for action results, confirmations, and settings rows. No raw tool names in UI. */
object ActionCopy {

    private val labels = mapOf(
        "set_timer" to "Timer",
        "set_alarm" to "Alarm",
        "control_torch" to "Flashlight",
        "set_volume" to "Volume",
        "open_app" to "Open app",
        "open_url" to "Open link",
        "device_status" to "Device status",
        "list_reminders" to "Reminders",
        "cancel_reminder" to "Cancel reminder",
        "list_notifications" to "Notifications",
        "dismiss_notification" to "Dismiss notification",
        "media_status" to "Now playing",
        "media_control" to "Media",
        "set_dnd" to "Do Not Disturb",
        "search_contacts" to "Contacts",
        "call_contact" to "Call",
        "compose_sms" to "Message",
        "compose_email" to "Email",
        "open_maps" to "Maps",
        "spotify_status" to "Spotify status",
        "spotify_search" to "Spotify search",
        "spotify_play" to "Spotify",
        "spotify_pause" to "Spotify",
        "spotify_next" to "Spotify",
        "spotify_previous" to "Spotify",
        "spotify_open" to "Spotify",
        "request_confirmation" to "Confirmation",
    )

    private val readOnly = setOf(
        "device_status",
        "list_reminders",
        "list_notifications",
        "media_status",
        "search_contacts",
        "spotify_status",
    )

    fun label(tool: String): String = labels[tool] ?: "Action"

    /** Transcript chip text, or null when a successful pure read adds no value. */
    fun chip(event: ActionEvent): ActionChip? {
        if (!event.ok) {
            return ActionChip("${label(event.tool)} failed · ${clip(event.message)}", ok = false)
        }
        if (event.tool in readOnly) return null
        if (event.tool == "request_confirmation") return confirmationChip(event.data)
        val data = event.data
        val text = when (event.tool) {
            "set_timer" -> timeLabel("Timer set", data?.optLong("triggerAt", 0L) ?: 0L)
            "set_alarm" -> timeLabel("Alarm set", data?.optLong("triggerAt", 0L) ?: 0L)
            "control_torch" -> if (data?.optBoolean("on", false) == true) "Flashlight on" else "Flashlight off"
            "set_volume" -> {
                val stream = data?.optString("stream").orEmpty()
                val percent = data?.optInt("actualPercent", -1) ?: -1
                val prefix = stream.replaceFirstChar { it.uppercase(Locale.US) }
                if (percent >= 0 && prefix.isNotEmpty()) "$prefix volume · $percent%" else "Volume changed"
            }
            "open_app" -> data?.optString("label").orEmpty().let {
                if (it.isEmpty()) "App opened" else "Opened $it"
            }
            "open_url" -> "Link opened"
            "cancel_reminder" -> "Reminder cancelled"
            "dismiss_notification" -> "Notification dismissed"
            "media_control" -> {
                val action = data?.optString("action").orEmpty()
                when (action) {
                    "play" -> "Media playing"
                    "pause" -> "Media paused"
                    "next" -> "Next track"
                    "previous" -> "Previous track"
                    "stop" -> "Media stopped"
                    else -> "Media changed"
                }
            }
            "set_dnd" -> when (data?.optString("actual").orEmpty()) {
                "off" -> "Do Not Disturb off"
                "priority" -> "DND · priority only"
                "alarms" -> "DND · alarms only"
                "none" -> "DND · total silence"
                else -> "Do Not Disturb changed"
            }
            "call_contact" -> data?.optString("name").orEmpty().let {
                if (it.isEmpty()) "Call started" else "Calling $it"
            }
            "compose_sms" -> "Message ready"
            "compose_email" -> "Email ready"
            "open_maps" -> "Maps opened"
            "spotify_search" -> if (data?.optBoolean("opened", false) == true) {
                "Spotify search opened"
            } else {
                val count = data?.optInt("count", 0) ?: 0
                "Spotify · $count result${if (count == 1) "" else "s"}"
            }
            "spotify_play" -> {
                val track = data?.optString("track").orEmpty()
                if (track.isEmpty()) "Spotify playing" else "Spotify · $track"
            }
            "spotify_pause" -> "Spotify paused"
            "spotify_next" -> "Next track"
            "spotify_previous" -> "Previous track"
            "spotify_open" -> "Spotify opened"
            else -> null
        } ?: return null
        return ActionChip(text, ok = true)
    }

    /**
     * Approval badges keep the summary in the collapsed state and the full request behind a tap,
     * because "Allowed" alone says nothing about what the user actually approved.
     */
    private fun confirmationChip(data: JSONObject?): ActionChip {
        val allowed = data?.optBoolean("allowed", false) == true
        val title = data?.optString("title").orEmpty().trim()
        val message = data?.optString("message").orEmpty().trim()
        val status = if (allowed) "Allowed" else "Declined"
        val text = if (title.isEmpty()) status else "$status · ${clip(title, 44)}"
        val detail = buildList {
            if (!allowed) add("You declined this action, so nothing was run.")
            if (message.isNotEmpty()) add(message)
        }.joinToString("\n\n").ifEmpty { null }
        return ActionChip(text, allowed, detail)
    }

    /** Title and detail shown in the Allow / Cancel sheet before a `confirm: true` tool runs. */
    fun confirmation(tool: String, args: JSONObject): ConfirmationCopy {
        val title = when (tool) {
            "set_timer" -> "Set a timer"
            "set_alarm" -> "Set an alarm"
            "control_torch" -> if (args.optBoolean("on", false)) {
                "Turn on the flashlight"
            } else {
                "Turn off the flashlight"
            }
            "set_volume" -> "Change the volume"
            "open_app" -> "Open an app"
            "open_url" -> "Open a link"
            "cancel_reminder" -> "Cancel a reminder"
            "set_dnd" -> "Change Do Not Disturb"
            "call_contact" -> {
                val name = args.optString("name").trim()
                val number = args.optString("number").trim()
                val who = name.ifEmpty { number }
                if (who.isEmpty()) "Place a call" else "Call $who"
            }
            else -> label(tool)
        }
        val detail = when (tool) {
            "set_timer" -> args.optInt("seconds", 0).let { seconds ->
                if (seconds > 0) "The timer will run for ${duration(seconds.toLong())}." else ""
            }
            "set_alarm" -> {
                val hour = args.optInt("hour", -1)
                val minute = args.optInt("minute", -1)
                if (hour in 0..23 && minute in 0..59) {
                    String.format(Locale.US, "The alarm will ring at %02d:%02d.", hour, minute)
                } else {
                    ""
                }
            }
            "control_torch" -> if (args.optBoolean("on", false)) {
                "The light stays on until you turn it off."
            } else {
                "The flashlight will turn off."
            }
            "set_volume" -> {
                val stream = args.optString("stream").orEmpty()
                val percent = args.optInt("percent", -1)
                if (stream.isNotEmpty() && percent in 0..100) {
                    "${stream.replaceFirstChar { it.uppercase(Locale.US) }} volume will be set to $percent percent."
                } else {
                    ""
                }
            }
            "open_app" -> args.optString("name").trim().let {
                if (it.isEmpty()) "" else "Jude will open \"$it\"."
            }
            "open_url" -> args.optString("url").trim().let {
                if (it.isEmpty()) "" else "Jude will open $it."
            }
            "cancel_reminder" -> args.optLong("id", -1L).let {
                if (it > 0) "Reminder $it will be removed." else ""
            }
            "set_dnd" -> when (args.optString("mode").lowercase(Locale.US)) {
                "off" -> "Do Not Disturb will be turned off, so notifications can sound again."
                "priority" -> "Only priority notifications will be allowed through."
                "alarms" -> "Only alarms will be allowed through."
                "none" -> "All notifications and calls will be silenced until it is turned off."
                else -> ""
            }
            "call_contact" -> {
                val name = args.optString("name").trim()
                val number = args.optString("number").trim()
                val who = name.ifEmpty { number }
                if (who.isEmpty()) "" else "Jude will place a phone call to $who."
            }
            else -> ""
        }
        return ConfirmationCopy(title, detail)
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

data class ConfirmationCopy(val title: String, val detail: String)
