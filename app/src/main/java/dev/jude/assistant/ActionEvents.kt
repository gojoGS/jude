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
 * [detail] is revealed when the badge is tapped, so an approval can show its structured request.
 */
data class ActionChip(
    val text: String,
    val ok: Boolean,
    val detail: ActionDetail? = null,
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
        "take_photo" to "Photo",
        "screenshot" to "Screenshot",
        "device_status" to "Device status",
        "location" to "Location",
        "list_reminders" to "Reminders",
        "cancel_reminder" to "Cancel reminder",
        "list_notifications" to "Notifications",
        "read_sms" to "Texts",
        "calendar_events" to "Calendar",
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
        "location",
        "list_reminders",
        "list_notifications",
        "read_sms",
        "calendar_events",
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
            "take_photo" -> "Camera opening"
            "screenshot" -> "Screen capture requested"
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
            "open_maps" -> if (data?.optBoolean("navigate", false) == true) {
                "Navigation started"
            } else {
                "Maps opened"
            }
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
     * Approval badges keep the summary in the collapsed state and the structured request behind
     * a tap, because "Allowed" alone says nothing about what the user actually approved.
     */
    private fun confirmationChip(data: JSONObject?): ActionChip {
        val allowed = data?.optBoolean("allowed", false) == true
        val title = data?.optString("title").orEmpty().trim()
        val status = if (allowed) "Allowed" else "Declined"
        val text = if (title.isEmpty()) status else "$status · ${clip(title, 44)}"
        val rawFields = data?.optJSONArray("fields")
        val fields = buildList {
            if (rawFields != null) {
                for (index in 0 until rawFields.length()) {
                    val field = rawFields.optJSONObject(index) ?: continue
                    val label = field.optString("label").trim()
                    val value = field.optString("value").trim()
                    if (label.isNotEmpty() && value.isNotEmpty()) add(DetailFact(label, value))
                }
            }
        }
        val note = buildList {
            if (!allowed) add("You declined this action, so nothing was run.")
            val caution = data?.optString("note").orEmpty().trim()
            if (caution.isNotEmpty()) add(caution)
        }.joinToString(" ")
        val detail = ActionDetail(
            kind = data?.optString("kind").orEmpty().trim(),
            summary = data?.optString("message").orEmpty().trim(),
            fields = fields,
            note = note,
        )
        return ActionChip(text, allowed, detail.takeIf { !it.isEmpty() })
    }

    /**
     * Structured content for the Allow / Cancel sheet before a `confirm: true` tool runs. Each
     * fact becomes its own row, so the user reads a form instead of a sentence.
     */
    fun confirmation(tool: String, args: JSONObject): ConfirmationRequest {
        val kind = "Phone action"
        return when (tool) {
            "set_timer" -> {
                val seconds = args.optInt("seconds", 0)
                ConfirmationRequest(
                    title = "Set a timer",
                    summary = "The timer starts counting down as soon as you allow it.",
                    kind = kind,
                    fields = fields(
                        "Duration" to if (seconds > 0) duration(seconds.toLong()) else "",
                        "Label" to args.optString("label"),
                    ),
                    allowLabel = "Start timer",
                )
            }
            "set_alarm" -> {
                val hour = args.optInt("hour", -1)
                val minute = args.optInt("minute", -1)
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
                        "Days" to alarmDays(args),
                    ),
                    allowLabel = "Set alarm",
                )
            }
            "control_torch" -> {
                val on = args.optBoolean("on", false)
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
            "set_volume" -> {
                val stream = args.optString("stream").trim()
                val percent = args.optInt("percent", -1)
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
            "open_app" -> ConfirmationRequest(
                title = "Open an app",
                summary = "The app opens on this phone.",
                kind = kind,
                fields = fields("App" to args.optString("name")),
                allowLabel = "Open app",
            )
            "open_url" -> ConfirmationRequest(
                title = "Open a link",
                summary = "The link opens in your browser.",
                kind = kind,
                fields = fields("Link" to args.optString("url")),
                allowLabel = "Open link",
            )
            "cancel_reminder" -> {
                val id = args.optLong("id", -1L)
                ConfirmationRequest(
                    title = "Cancel a reminder",
                    summary = "The reminder is removed from this phone.",
                    kind = kind,
                    fields = fields("Reminder" to if (id > 0) "#$id" else ""),
                    allowLabel = "Remove",
                )
            }
            "set_dnd" -> {
                val mode = args.optString("mode").lowercase(Locale.US)
                val summary = when (mode) {
                    "off" -> "Do Not Disturb turns off, so notifications can sound again."
                    "priority" -> "Only priority notifications will be allowed through."
                    "alarms" -> "Only alarms will be allowed through."
                    "none" -> "All notifications and calls will be silenced until it is turned off."
                    else -> ""
                }
                val modeLabel = when (mode) {
                    "off" -> "Off"
                    "priority" -> "Priority notifications only"
                    "alarms" -> "Alarms only"
                    "none" -> "Total silence"
                    else -> ""
                }
                ConfirmationRequest(
                    title = "Change Do Not Disturb",
                    summary = summary,
                    kind = kind,
                    fields = fields("Mode" to modeLabel),
                    allowLabel = if (mode == "off") "Turn off" else "Turn on",
                )
            }
            "call_contact" -> {
                val name = args.optString("name").trim()
                val number = args.optString("number").trim()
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
            else -> ConfirmationRequest(title = label(tool), kind = kind)
        }
    }

    /** Drops blank pairs so the sheet never shows an empty row. */
    private fun fields(vararg pairs: Pair<String, String?>): List<DetailFact> =
        pairs.mapNotNull { (label, value) ->
            val text = value?.trim().orEmpty()
            if (text.isEmpty()) null else DetailFact(label, text)
        }

    private fun alarmDays(args: JSONObject): String {
        val raw = args.optJSONArray("days") ?: return "One time"
        val days = (0 until raw.length()).mapNotNull { index ->
            raw.optInt(index, 0).takeIf { it in 1..7 }
        }.distinct()
        if (days.isEmpty()) return "One time"
        if (days.size == 7) return "Every day"
        val names = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
        return days.sorted().joinToString(", ") { names[it - 1] }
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
