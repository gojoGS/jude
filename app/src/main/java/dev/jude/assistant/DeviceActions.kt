package dev.jude.assistant

import android.app.Notification
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.media.AudioManager
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.CancellationSignal
import android.os.PowerManager
import android.service.notification.StatusBarNotification
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.time.ZoneId
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt

/** Result of one phone action. `data` is optional structured detail for the agent. */
data class ActionResult(val ok: Boolean, val message: String, val data: JSONObject? = null)

/**
 * Executes the `phone_*` MCP tools on the device. Non-UI actions work from the background service;
 * intents that open another app require a visible Jude activity because Android blocks background
 * activity launches.
 *
 * Timers and alarms are owned by Jude (AlarmManager + reminder store), so they work with the screen
 * off and survive a reboot, unlike the Clock intents used before.
 */
class DeviceActions(context: Context) {

    private val context = context.applicationContext
    private val reminders = ReminderStore(this.context)
    private val scheduler = ReminderScheduler(this.context)

    private data class AppEntry(val label: String, val packageName: String, val activityName: String)

    fun execute(tool: String, args: JSONObject): ActionResult {
        if (!ActionSettings.actionsEnabled(context)) {
            return ActionResult(false, "Actions are turned off in Jude settings.")
        }
        if (!ActionSettings.isToolEnabled(context, tool)) {
            return ActionResult(false, "The $tool action is turned off in Jude settings.")
        }
        return when (tool) {
            "set_timer" -> setTimer(args)
            "set_alarm" -> setAlarm(args)
            "control_torch" -> controlTorch(args)
            "set_volume" -> setVolume(args)
            "open_app" -> openApp(args)
            "open_url" -> openUrl(args)
            "take_photo" -> takePhoto()
            "screenshot" -> screenshot()
            "device_status" -> deviceStatus()
            "location" -> location(args)
            "list_reminders" -> listReminders()
            "cancel_reminder" -> cancelReminder(args)
            "list_notifications" -> listNotifications(args)
            "read_sms" -> readSms(args)
            "calendar_events" -> calendarEvents(args)
            "dismiss_notification" -> dismissNotification(args)
            "media_status" -> mediaStatus()
            "media_control" -> mediaControl(args)
            "set_dnd" -> setDnd(args)
            "search_contacts" -> searchContacts(args)
            "call_contact" -> callContact(args)
            "compose_sms" -> composeSms(args)
            "compose_email" -> composeEmail(args)
            "open_maps" -> openMaps(args)
            "spotify_status" -> spotifyStatus()
            "spotify_search" -> spotifySearch(args)
            "spotify_play" -> spotifyPlay(args)
            "spotify_pause" -> spotifyTransport("pause")
            "spotify_next" -> spotifyTransport("next")
            "spotify_previous" -> spotifyTransport("previous")
            "spotify_open" -> spotifyOpen(args)
            "request_confirmation" -> ActionResult(
                false,
                "Confirmation prompts must go through the bridge.",
            )
            else -> ActionResult(false, "Unknown action: $tool")
        }
    }

    /**
     * Show the Allow / Cancel sheet and wait for the user. The MCP result is always
     * `{ allowed }`; a timeout or an unavailable screen reports `allowed:false`.
     */
    fun requestConfirmation(args: JSONObject, done: (ActionResult) -> Unit) {
        if (!ActionSettings.actionsEnabled(context)) {
            return done(confirmationResult(false, "Actions are turned off in Jude settings."))
        }
        if (!ActionSettings.isToolEnabled(context, "request_confirmation")) {
            return done(confirmationResult(false, "Confirmation prompts are turned off in Jude settings."))
        }
        val title = args.optString("title").trim()
        val message = args.optString("message").trim()
        val kind = args.optString("kind").trim()
        val note = args.optString("note").trim()
        val allowLabel = args.optString("allowLabel").trim()
        if (title.isEmpty() || title.length > 80) {
            return done(confirmationResult(false, "Confirmation title must be 1 to 80 characters."))
        }
        if (kind.length > 24) {
            return done(confirmationResult(false, "Confirmation kind can be at most 24 characters."))
        }
        if (message.length > 300) {
            return done(confirmationResult(false, "Confirmation message can be at most 300 characters."))
        }
        if (note.length > 200) {
            return done(confirmationResult(false, "Confirmation note can be at most 200 characters."))
        }
        if (allowLabel.length > 24) {
            return done(confirmationResult(false, "Confirmation button label can be at most 24 characters."))
        }
        val fields = ArrayList<DetailFact>()
        val rawFields = args.optJSONArray("fields")
        if (rawFields != null) {
            if (rawFields.length() > 8) {
                return done(confirmationResult(false, "A confirmation can show at most 8 fields."))
            }
            for (index in 0 until rawFields.length()) {
                val field = rawFields.optJSONObject(index)
                    ?: return done(confirmationResult(false, "Every confirmation field needs a label and a value."))
                val label = field.optString("label").trim()
                val value = field.optString("value").trim()
                if (label.isEmpty() || label.length > 24 || value.isEmpty() || value.length > 160) {
                    return done(
                        confirmationResult(
                            false,
                            "A confirmation field needs a label of 1 to 24 and a value of 1 to 160 characters.",
                        ),
                    )
                }
                fields.add(DetailFact(label, value))
            }
        }
        if (message.isEmpty() && fields.isEmpty()) {
            return done(confirmationResult(false, "Confirmation needs a message or at least one field."))
        }
        val request = ConfirmationRequest(
            title = title,
            summary = message,
            kind = kind,
            fields = fields,
            note = note,
            allowLabel = allowLabel.ifEmpty { "Allow" },
        )
        val shown = ConfirmationGate.request(request) { allowed ->
            // Echo the request back so the transcript badge can show what was approved.
            val echoedFields = JSONArray(
                fields.map { JSONObject().put("label", it.label).put("value", it.value) },
            )
            done(
                ActionResult(
                    true,
                    if (allowed) {
                        "The user allowed \"$title\"."
                    } else {
                        "The user declined \"$title\" or did not answer."
                    },
                    JSONObject()
                        .put("allowed", allowed)
                        .put("title", title)
                        .put("message", message)
                        .put("kind", kind)
                        .put("fields", echoedFields)
                        .put("note", note)
                        .put("allowLabel", request.allowLabel),
                ),
            )
        }
        if (!shown) {
            done(
                confirmationResult(
                    false,
                    "Jude needs the conversation screen open to ask for confirmation.",
                ),
            )
        }
    }

    private fun confirmationResult(allowed: Boolean, message: String): ActionResult =
        ActionResult(false, message, JSONObject().put("allowed", allowed))

    // ------------------------------------------------------------------ timers

    private fun setTimer(args: JSONObject): ActionResult {
        val seconds = args.optInt("seconds", 0)
        if (seconds <= 0) return ActionResult(false, "Timer length must be at least one second.")
        if (seconds > 86400) return ActionResult(false, "Timers can run for at most 24 hours.")
        val label = args.optString("label").trim().take(80)
        val now = System.currentTimeMillis()
        val reminder = Reminder(
            id = reminders.nextId(),
            kind = "timer",
            triggerAt = now + seconds * 1000L,
            label = label,
            createdAt = now,
        )
        reminders.add(reminder)
        val scheduled = scheduler.schedule(reminder)
        if (!scheduled.scheduled) {
            reminders.remove(reminder.id)
            return ActionResult(false, "Android refused to schedule the timer.")
        }
        val warning = if (!notificationsEnabled()) {
            " Notifications are off, so it will not alert you."
        } else if (!scheduled.exact) {
            " Android may fire it a little late."
        } else {
            ""
        }
        return ActionResult(
            true,
            "Timer set for ${duration(seconds.toLong())}.$warning",
            JSONObject()
                .put("id", reminder.id)
                .put("kind", "timer")
                .put("triggerAt", reminder.triggerAt)
                .put("exact", scheduled.exact)
                .put("notifications", notificationsEnabled()),
        )
    }

    private fun setAlarm(args: JSONObject): ActionResult {
        val hour = args.optInt("hour", -1)
        val minute = args.optInt("minute", -1)
        if (hour !in 0..23 || minute !in 0..59) {
            return ActionResult(false, "Alarm needs an hour from 0 to 23 and a minute from 0 to 59.")
        }
        val label = args.optString("label").trim().take(80)
        val days = ArrayList<Int>()
        val rawDays: JSONArray? = args.optJSONArray("days")
        if (rawDays != null) {
            for (i in 0 until rawDays.length()) {
                val day = rawDays.optInt(i, 0)
                if (day !in 1..7) return ActionResult(false, "Alarm days must be 1 (Sunday) to 7 (Saturday).")
                days.add(day)
            }
        }
        val now = System.currentTimeMillis()
        val triggerAt = ReminderScheduler.nextAlarmTime(hour, minute, days.toSet(), now)
        val reminder = Reminder(
            id = reminders.nextId(),
            kind = "alarm",
            triggerAt = triggerAt,
            label = label,
            days = days,
            hour = hour,
            minute = minute,
            createdAt = now,
        )
        reminders.add(reminder)
        val scheduled = scheduler.schedule(reminder)
        if (!scheduled.scheduled) {
            reminders.remove(reminder.id)
            return ActionResult(false, "Android refused to schedule the alarm.")
        }
        val time = String.format(Locale.US, "%02d:%02d", hour, minute)
        val repeat = if (days.isEmpty()) "" else " Repeating ${dayNames(days)}."
        val warning = if (!notificationsEnabled()) {
            " Notifications are off, so it will not alert you."
        } else if (!scheduled.exact) {
            " Android may fire it a little late."
        } else {
            ""
        }
        return ActionResult(
            true,
            "Alarm set for $time.$repeat$warning",
            JSONObject()
                .put("id", reminder.id)
                .put("kind", "alarm")
                .put("triggerAt", reminder.triggerAt)
                .put("hour", hour)
                .put("minute", minute)
                .put("days", JSONArray(days))
                .put("exact", scheduled.exact)
                .put("notifications", notificationsEnabled()),
        )
    }

    private fun listReminders(): ActionResult {
        val all = reminders.all()
        if (all.isEmpty()) return ActionResult(true, "There are no timers or alarms.")
        val array = JSONArray()
        for (reminder in all) {
            array.put(
                JSONObject()
                    .put("id", reminder.id)
                    .put("kind", reminder.kind)
                    .put("triggerAt", reminder.triggerAt)
                    .put("at", formatReminderTime(reminder))
                    .put("label", reminder.label)
                    .put("days", JSONArray(reminder.days)),
            )
        }
        return ActionResult(
            true,
            "You have ${all.size} reminder${if (all.size == 1) "" else "s"}.",
            JSONObject().put("reminders", array),
        )
    }

    private fun cancelReminder(args: JSONObject): ActionResult {
        val id = args.optLong("id", -1L)
        if (id <= 0) return ActionResult(false, "A reminder id is required.")
        val reminder = reminders.get(id) ?: return ActionResult(false, "No reminder has id $id.")
        scheduler.cancel(id)
        reminders.remove(id)
        return ActionResult(true, "Cancelled ${formatReminderTime(reminder)} reminder.")
    }

    private fun formatReminderTime(reminder: Reminder): String {
        val pattern = if (reminder.kind == "alarm") "EEE HH:mm" else "HH:mm"
        return SimpleDateFormat(pattern, Locale.getDefault()).format(Date(reminder.triggerAt))
    }

    private fun dayNames(days: List<Int>): String = days.joinToString(", ") {
        when (it) {
            Calendar.SUNDAY -> "Sun"
            Calendar.MONDAY -> "Mon"
            Calendar.TUESDAY -> "Tue"
            Calendar.WEDNESDAY -> "Wed"
            Calendar.THURSDAY -> "Thu"
            Calendar.FRIDAY -> "Fri"
            Calendar.SATURDAY -> "Sat"
            else -> "?"
        }
    }

    private fun notificationsEnabled(): Boolean =
        context.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() ?: true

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

    // ------------------------------------------------------------------- torch

    private fun controlTorch(args: JSONObject): ActionResult {
        val on = args.optBoolean("on", false)
        val manager = context.getSystemService(CameraManager::class.java)
            ?: return ActionResult(false, "Camera service is not available.")
        val cameraId = try {
            manager.cameraIdList.firstOrNull { id ->
                manager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        } catch (e: Exception) {
            return ActionResult(false, "Could not query the camera: ${e.message}")
        } ?: return ActionResult(false, "This phone reports no flashlight.")

        return try {
            manager.setTorchMode(cameraId, on)
            ActionResult(
                true,
                if (on) "Flashlight on." else "Flashlight off.",
                JSONObject().put("on", on),
            )
        } catch (e: Exception) {
            ActionResult(false, "Could not switch the flashlight: ${e.message}")
        }
    }

    // ------------------------------------------------------------------ volume

    private fun setVolume(args: JSONObject): ActionResult {
        val name = args.optString("stream").lowercase(Locale.US)
        val stream = when (name) {
            "media" -> AudioManager.STREAM_MUSIC
            "ring" -> AudioManager.STREAM_RING
            "alarm" -> AudioManager.STREAM_ALARM
            "notification" -> AudioManager.STREAM_NOTIFICATION
            else -> return ActionResult(false, "Stream must be media, ring, alarm, or notification.")
        }
        val percent = args.optInt("percent", -1)
        if (percent !in 0..100) return ActionResult(false, "Volume percent must be between 0 and 100.")

        val audio = context.getSystemService(AudioManager::class.java)
            ?: return ActionResult(false, "Audio service is not available.")
        return try {
            val max = audio.getStreamMaxVolume(stream)
            val target = (max * percent / 100f).roundToInt()
            audio.setStreamVolume(stream, target, 0)
            val actual = audio.getStreamVolume(stream)
            val actualPercent = if (max > 0) (actual * 100f / max).roundToInt() else 0
            val verified = actual == target
            ActionResult(
                true,
                if (verified) {
                    "${name.replaceFirstChar { it.uppercase() }} volume set to $actualPercent percent."
                } else {
                    "Asked for $percent percent, but $name volume is now $actualPercent percent."
                },
                JSONObject()
                    .put("stream", name)
                    .put("requestedPercent", percent)
                    .put("actualPercent", actualPercent)
                    .put("verified", verified),
            )
        } catch (e: Exception) {
            ActionResult(false, "Could not change $name volume: ${e.message}")
        }
    }

    // ---------------------------------------------------------------- app / url

    private fun openApp(args: JSONObject): ActionResult {
        val query = args.optString("name").trim()
        if (query.isEmpty()) return ActionResult(false, "App name is required.")
        val apps = launcherApps()
        if (apps.isEmpty()) {
            return ActionResult(false, "No launchable apps are visible to Jude. Check package visibility.")
        }
        val needle = query.lowercase(Locale.US)
        val exact = apps.filter { it.label.lowercase(Locale.US) == needle || it.packageName == query }
        if (exact.size == 1) return launchApp(exact.first())
        if (exact.size > 1) return chooseApp(query, exact)

        val prefix = apps.filter { it.label.lowercase(Locale.US).startsWith(needle) }
        if (prefix.size == 1) return launchApp(prefix.first())
        if (prefix.size > 1) return chooseApp(query, prefix)

        val contains = apps.filter { it.label.lowercase(Locale.US).contains(needle) }
        if (contains.size == 1) return launchApp(contains.first())
        if (contains.size > 1) return chooseApp(query, contains)

        return ActionResult(false, "No installed app matches \"$query\".")
    }

    private fun chooseApp(query: String, candidates: List<AppEntry>): ActionResult {
        val distinct = candidates.distinctBy { it.packageName }.take(5)
        val names = distinct.joinToString(", ") { it.label }
        val data = JSONObject().put(
            "candidates",
            JSONArray(distinct.map { it.label }),
        )
        return ActionResult(
            false,
            "Several apps match \"$query\": $names. Ask which one the user meant.",
            data,
        )
    }

    private fun launchApp(app: AppEntry): ActionResult {
        if (ActionSettings.isPackageBlocked(context, app.packageName)) {
            return ActionResult(
                false,
                "${app.label} is blocked in Jude settings, so I cannot open it.",
                JSONObject().put("package", app.packageName).put("blocked", true),
            )
        }
        val intent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setComponent(ComponentName(app.packageName, app.activityName))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return launch(intent, "Opening ${app.label}.", {
            JSONObject().put("package", app.packageName).put("label", app.label)
        })
    }

    private fun launcherApps(): List<AppEntry> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return try {
            pm.queryIntentActivities(intent, 0)
                .mapNotNull { info ->
                    val activityInfo = info.activityInfo ?: return@mapNotNull null
                    AppEntry(
                        label = info.loadLabel(pm).toString(),
                        packageName = activityInfo.packageName,
                        activityName = activityInfo.name,
                    )
                }
                .distinctBy { it.packageName }
                .sortedBy { it.label.lowercase(Locale.US) }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun openUrl(args: JSONObject): ActionResult {
        val raw = args.optString("url").trim()
        if (raw.isEmpty()) return ActionResult(false, "URL is required.")
        val uri = Uri.parse(raw)
        val scheme = uri.scheme?.lowercase(Locale.US)
        if (scheme != "http" && scheme != "https") {
            return ActionResult(false, "Only http and https URLs can be opened.")
        }
        return launch(Intent(Intent.ACTION_VIEW, uri), "Opening the link.", {
            JSONObject().put("url", raw)
        })
    }

    /**
     * Returns before the person takes the photo: the MCP call must never hold a worker while a
     * camera is open. [PhotoCaptureActivity] stages the result in the conversation composer.
     */
    private fun takePhoto(): ActionResult = launch(
        Intent(context, PhotoCaptureActivity::class.java),
        "Opening the camera. The photo is not attached yet: take it and confirm, and Jude stages " +
            "it in the conversation composer. Nothing is sent automatically.",
        { JSONObject().put("awaiting_capture", "photo") },
    )

    /**
     * Returns as soon as the consent dialog is requested. The service captures one frame only
     * after the person allows it, then stages it in the conversation composer.
     */
    private fun screenshot(): ActionResult = launch(
        Intent(context, ScreenCaptureActivity::class.java),
        "Requesting screen capture permission. If the user allows it, Jude captures one frame and " +
            "stages it in the conversation composer. Nothing is sent automatically.",
        { JSONObject().put("awaiting_consent", "screen") },
    )

    private fun launch(
        intent: Intent,
        successMessage: String,
        data: () -> JSONObject,
    ): ActionResult = launch(listOf(intent), successMessage, data)

    /** Tries each intent in order, skipping handlers the phone does not have. */
    private fun launch(
        intents: List<Intent>,
        successMessage: String,
        data: () -> JSONObject,
    ): ActionResult {
        if (!AppVisibility.visible) {
            return ActionResult(
                false,
                "That needs Jude open on screen. Android blocks background app launches.",
            )
        }
        for (intent in intents) {
            try {
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return ActionResult(true, successMessage, data())
            } catch (e: ActivityNotFoundException) {
                continue
            } catch (e: SecurityException) {
                return ActionResult(false, "Android blocked that action: ${e.message}")
            } catch (e: Exception) {
                return ActionResult(false, "Could not start the action: ${e.message}")
            }
        }
        return ActionResult(false, "No app on the phone can handle that action.")
    }

    // ----------------------------------------------------------- notifications

    private fun listNotifications(args: JSONObject): ActionResult {
        val limit = if (args.has("limit")) args.optInt("limit", 0) else 10
        if (limit !in 1..20) {
            return ActionResult(false, "Notification limit must be between 1 and 20.")
        }
        if (!CapabilityState.notificationAccess(context)) {
            return ActionResult(false, notificationAccessHint())
        }
        if (!JudeNotificationListener.ensureConnected(context)) {
            return ActionResult(false, listenerNotConnectedMessage)
        }
        val active = JudeNotificationListener.activeNotifications()
            ?: return ActionResult(false, listenerNotConnectedMessage)
        if (active.isEmpty()) {
            return ActionResult(
                true,
                "No notifications are active.",
                JSONObject().put("notifications", JSONArray()),
            )
        }
        val sorted = active.sortedByDescending { it.postTime }.take(limit)
        val array = JSONArray()
        for (notification in sorted) {
            array.put(notificationJson(notification))
        }
        return ActionResult(
            true,
            "You have ${active.size} active notification${if (active.size == 1) "" else "s"}.",
            JSONObject().put("notifications", array).put("total", active.size),
        )
    }

    private fun notificationJson(notification: StatusBarNotification): JSONObject {
        val extras = notification.notification.extras
        val title = safeNotificationText(extras.getCharSequence(Notification.EXTRA_TITLE), 120)
        val body = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT)
        return JSONObject()
            .put("key", notification.key)
            .put("package", notification.packageName)
            .put("app", appLabel(notification.packageName))
            .put("title", title)
            .put("text", safeNotificationText(body, 240))
            .put("postedAt", notification.postTime)
            .put("ongoing", notification.isOngoing)
            .put("clearable", notification.isClearable)
    }

    private fun dismissNotification(args: JSONObject): ActionResult {
        val key = args.optString("key").trim()
        if (key.isEmpty() || key.length > 500) {
            return ActionResult(false, "A notification key is required.")
        }
        if (!CapabilityState.notificationAccess(context)) {
            return ActionResult(false, notificationAccessHint())
        }
        if (!JudeNotificationListener.ensureConnected(context)) {
            return ActionResult(false, listenerNotConnectedMessage)
        }
        val active = JudeNotificationListener.activeNotifications()
            ?: return ActionResult(false, listenerNotConnectedMessage)
        val target = active.firstOrNull { it.key == key }
            ?: return ActionResult(false, "No active notification has that key.")
        if (!target.isClearable) {
            return ActionResult(false, "That notification is ongoing, so Android will not let Jude dismiss it.")
        }
        if (!JudeNotificationListener.cancelNotification(key)) {
            return ActionResult(false, "Android did not dismiss that notification.")
        }
        val label = appLabel(target.packageName)
        return ActionResult(
            true,
            "Dismissed the $label notification.",
            JSONObject().put("key", key).put("package", target.packageName).put("app", label),
        )
    }

    private fun notificationAccessHint(): String =
        "Notification access is not granted. Open Jude settings, Actions, Access, and turn on notification access for Jude."

    private val listenerNotConnectedMessage =
        "Notification access is enabled, but the listener is not connected yet. Open Jude once, then try again."

    private fun safeNotificationText(value: CharSequence?, limit: Int): String {
        if (value == null) return ""
        var text = value.toString().replace(Regex("\\s+"), " ").trim()
        // Messaging and bank codes are one-time secrets; keep the notification useful but not the code.
        if (otpHint.containsMatchIn(text)) text = otpCode.replace(text, "••••")
        return if (text.length <= limit) text else text.take(limit - 1).trimEnd() + "…"
    }

    private fun appLabel(packageName: String): String = try {
        val info = context.packageManager.getApplicationInfo(packageName, 0)
        context.packageManager.getApplicationLabel(info).toString()
    } catch (e: Exception) {
        packageName
    }

    // ------------------------------------------------------------------- media

    private fun mediaStatus(): ActionResult {
        if (!CapabilityState.notificationAccess(context)) {
            return ActionResult(false, notificationAccessHint())
        }
        val sessions = activeMediaSessions()
            ?: return ActionResult(false, notificationAccessHint())
        if (sessions.isEmpty()) {
            return ActionResult(
                true,
                "Nothing is playing.",
                JSONObject().put("playing", false).put("controls", JSONObject()),
            )
        }
        // Prefer the session that is actually playing; a paused session is still worth reporting.
        val controller = sessions.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: sessions.first()
        val label = appLabel(controller.packageName)
        val metadata = controller.metadata
        val title = metadata?.description?.title?.toString()?.trim().orEmpty()
        val artist = metadata?.description?.subtitle?.toString()?.trim()
            ?: metadata?.getString(android.media.MediaMetadata.METADATA_KEY_ARTIST)?.trim().orEmpty()
        val album = metadata?.getString(android.media.MediaMetadata.METADATA_KEY_ALBUM)?.trim().orEmpty()
        val playing = controller.playbackState?.state == PlaybackState.STATE_PLAYING
        val what = listOfNotNull(
            label.takeIf { it.isNotBlank() },
            title.takeIf { it.isNotBlank() },
            artist.takeIf { it.isNotBlank() },
        ).joinToString(" · ")
        val message = if (playing) "Playing $what." else "$what is paused."
        return ActionResult(
            true,
            message,
            JSONObject()
                .put("package", controller.packageName)
                .put("app", label)
                .put("title", title)
                .put("artist", artist)
                .put("album", album)
                .put("playing", playing)
                .put("controls", mediaControls(controller)),
        )
    }

    private fun mediaControl(args: JSONObject): ActionResult {
        val action = args.optString("action").lowercase(Locale.US)
        val required = when (action) {
            "play" -> PlaybackState.ACTION_PLAY
            "pause" -> PlaybackState.ACTION_PAUSE
            "next" -> PlaybackState.ACTION_SKIP_TO_NEXT
            "previous" -> PlaybackState.ACTION_SKIP_TO_PREVIOUS
            "stop" -> PlaybackState.ACTION_STOP
            else -> return ActionResult(false, "Media action must be play, pause, next, previous, or stop.")
        }
        if (!CapabilityState.notificationAccess(context)) {
            return ActionResult(false, notificationAccessHint())
        }
        val sessions = activeMediaSessions()
            ?: return ActionResult(false, notificationAccessHint())
        if (sessions.isEmpty()) {
            return ActionResult(false, "Nothing is playing, so there is no media session to control.")
        }
        val controller = sessions.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: sessions.first()
        val label = appLabel(controller.packageName)
        val available = controller.playbackState?.actions ?: 0L
        if (available and required == 0L) {
            return ActionResult(false, "$label does not offer that control right now.")
        }
        try {
            val controls = controller.transportControls
            when (action) {
                "play" -> controls.play()
                "pause" -> controls.pause()
                "next" -> controls.skipToNext()
                "previous" -> controls.skipToPrevious()
                "stop" -> controls.stop()
            }
        } catch (e: Exception) {
            return ActionResult(false, "Could not control $label: ${e.message}")
        }
        val playing = controller.playbackState?.state == PlaybackState.STATE_PLAYING
        val message = when (action) {
            "play" -> "Playing $label."
            "pause" -> "Paused $label."
            "next" -> "Skipped to the next track."
            "previous" -> "Went back to the previous track."
            else -> "Stopped $label."
        }
        return ActionResult(
            true,
            message,
            JSONObject()
                .put("action", action)
                .put("package", controller.packageName)
                .put("app", label)
                .put("playing", playing),
        )
    }

    private fun activeMediaSessions(): List<MediaController>? {
        val manager = context.getSystemService(MediaSessionManager::class.java) ?: return null
        return try {
            manager.getActiveSessions(CapabilityState.listenerComponent(context))
        } catch (e: SecurityException) {
            null
        } catch (e: Exception) {
            null
        }
    }

    private fun mediaControls(controller: MediaController): JSONObject {
        val actions = controller.playbackState?.actions ?: 0L
        return JSONObject()
            .put("play", actions and PlaybackState.ACTION_PLAY != 0L)
            .put("pause", actions and PlaybackState.ACTION_PAUSE != 0L)
            .put("next", actions and PlaybackState.ACTION_SKIP_TO_NEXT != 0L)
            .put("previous", actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS != 0L)
            .put("stop", actions and PlaybackState.ACTION_STOP != 0L)
    }

    // --------------------------------------------------------------------- DND

    private fun setDnd(args: JSONObject): ActionResult {
        val mode = args.optString("mode").lowercase(Locale.US)
        val filter = when (mode) {
            "off" -> NotificationManager.INTERRUPTION_FILTER_ALL
            "priority" -> NotificationManager.INTERRUPTION_FILTER_PRIORITY
            "alarms" -> NotificationManager.INTERRUPTION_FILTER_ALARMS
            "none" -> NotificationManager.INTERRUPTION_FILTER_NONE
            else -> return ActionResult(false, "DND mode must be off, priority, alarms, or none.")
        }
        if (!CapabilityState.dndAccess(context)) {
            return ActionResult(
                false,
                "Do Not Disturb access is not granted. Open Jude settings, Actions, Access, and grant DND access.",
            )
        }
        val manager = CapabilityState.dndManager(context)
            ?: return ActionResult(false, "Notification service is not available.")
        if (manager.currentInterruptionFilter == filter) {
            val current = dndMode(manager.currentInterruptionFilter)
            return ActionResult(
                true,
                "Do Not Disturb is already ${describeDnd(current)}.",
                JSONObject().put("requested", mode).put("actual", current).put("verified", true),
            )
        }
        return try {
            manager.setInterruptionFilter(filter)
            val actual = dndMode(manager.currentInterruptionFilter)
            ActionResult(
                true,
                "Do Not Disturb is now ${describeDnd(actual)}.",
                JSONObject()
                    .put("requested", mode)
                    .put("actual", actual)
                    .put("verified", actual == mode),
            )
        } catch (e: Exception) {
            ActionResult(false, "Could not change Do Not Disturb: ${e.message}")
        }
    }

    private fun dndMode(filter: Int): String = when (filter) {
        NotificationManager.INTERRUPTION_FILTER_ALL -> "off"
        NotificationManager.INTERRUPTION_FILTER_PRIORITY -> "priority"
        NotificationManager.INTERRUPTION_FILTER_ALARMS -> "alarms"
        NotificationManager.INTERRUPTION_FILTER_NONE -> "none"
        else -> "unknown"
    }

    private fun describeDnd(mode: String): String = when (mode) {
        "off" -> "off"
        "priority" -> "priority only"
        "alarms" -> "alarms only"
        "none" -> "total silence"
        else -> mode
    }

    // ---------------------------------------------------------------- contacts

    private fun searchContacts(args: JSONObject): ActionResult {
        val query = args.optString("query").trim()
        if (query.isEmpty() || query.length > 80) {
            return ActionResult(false, "Contact search needs 1 to 80 characters.")
        }
        val limit = if (args.has("limit")) args.optInt("limit", 0) else 5
        if (limit !in 1..10) {
            return ActionResult(false, "Contact limit must be between 1 and 10.")
        }
        if (!CapabilityState.contactsGranted(context)) {
            return ActionResult(
                false,
                "Jude does not have contacts permission. Open Jude settings, Actions, Access, and grant contacts.",
            )
        }
        val matches = try {
            ContactLookup.search(context, query, limit)
        } catch (e: SecurityException) {
            return ActionResult(
                false,
                "Android blocked the contacts lookup. Grant contacts access in Jude settings, Actions, Access.",
            )
        } catch (e: Exception) {
            return ActionResult(false, "Could not read contacts: ${e.message}")
        }
        if (matches.isEmpty()) {
            return ActionResult(
                true,
                "No contacts match \"$query\".",
                JSONObject().put("contacts", JSONArray()),
            )
        }
        val array = JSONArray()
        for (entry in matches) {
            array.put(contactJson(entry))
        }
        return ActionResult(
            true,
            "Found ${matches.size} contact${if (matches.size == 1) "" else "s"} matching \"$query\".",
            JSONObject().put("contacts", array),
        )
    }

    private fun contactJson(entry: ContactEntry): JSONObject = JSONObject()
        .put("name", ContactLookup.displayName(entry))
        .put("phones", JSONArray(entry.phones))
        .put("emails", JSONArray(entry.emails))

    private sealed class Recipient {
        data class One(val name: String, val number: String) : Recipient()
        data class Ambiguous(val candidates: List<Pair<String, String>>) : Recipient()
        data class Failed(val message: String) : Recipient()
    }

    /**
     * Resolve "call Anna" or "call Anna at +36..." to exactly one number. Ambiguity is returned to
     * the agent as candidates; nothing is guessed.
     */
    private fun resolveRecipient(name: String, number: String): Recipient {
        if (name.isBlank() && number.isBlank()) {
            return Recipient.Failed("A contact name or phone number is required.")
        }
        if (number.isNotBlank()) {
            val digits = ContactLookup.normalizedNumber(number)
            if (digits.length < 3 || digits.length > 20) {
                return Recipient.Failed("That phone number does not look valid.")
            }
            if (name.isBlank()) return Recipient.One(number.trim(), number.trim())
            if (!CapabilityState.contactsGranted(context)) {
                return Recipient.Failed(
                    "Jude does not have contacts permission. Open Jude settings, Actions, Access, and grant contacts.",
                )
            }
            val entries = try {
                ContactLookup.search(context, name, 10)
            } catch (e: Exception) {
                return Recipient.Failed("Could not read contacts: ${e.message}")
            }
            for (entry in entries) {
                entry.phones.firstOrNull { ContactLookup.sameNumber(it, number) }?.let {
                    return Recipient.One(ContactLookup.displayName(entry), it)
                }
            }
            return Recipient.Failed("No number matching $number was found for \"$name\".")
        }

        if (!CapabilityState.contactsGranted(context)) {
            return Recipient.Failed(
                "Jude does not have contacts permission. Open Jude settings, Actions, Access, and grant contacts.",
            )
        }
        val entries = try {
            ContactLookup.search(context, name, 10)
        } catch (e: Exception) {
            return Recipient.Failed("Could not read contacts: ${e.message}")
        }.filter { it.phones.isNotEmpty() }
        if (entries.isEmpty()) return Recipient.Failed("No contact with a phone number matches \"$name\".")

        val candidates = entries
            .flatMap { entry -> entry.phones.map { phone -> ContactLookup.displayName(entry) to phone } }
            .distinctBy { (_, phone) -> ContactLookup.normalizedNumber(phone) }
        return when (candidates.size) {
            0 -> Recipient.Failed("No contact with a phone number matches \"$name\".")
            1 -> candidates.first().let { Recipient.One(it.first, it.second) }
            else -> Recipient.Ambiguous(candidates.take(5))
        }
    }

    private fun callContact(args: JSONObject): ActionResult {
        val resolved = resolveRecipient(
            args.optString("name").trim(),
            args.optString("number").trim(),
        )
        when (resolved) {
            is Recipient.Failed -> return ActionResult(false, resolved.message)
            is Recipient.Ambiguous -> return ambiguousRecipient("call", resolved.candidates)
            is Recipient.One -> Unit
        }
        val target = resolved as Recipient.One
        if (!CapabilityState.callGranted(context)) {
            return ActionResult(
                false,
                "Jude does not have phone-call permission. Open Jude settings, Actions, Access, and allow Phone.",
            )
        }
        val uri = Uri.parse("tel:" + dialableNumber(target.number))
        return launch(Intent(Intent.ACTION_CALL, uri), "Calling ${target.name}.", {
            JSONObject().put("name", target.name).put("number", target.number)
        })
    }

    private fun dialableNumber(raw: String): String {
        val digits = ContactLookup.normalizedNumber(raw)
        return if (raw.trim().startsWith("+")) "+$digits" else digits
    }

    // -------------------------------------------------------- SMS, mail, maps

    /**
     * Reads recent texts. With SMS access this is the real inbox (newest first); otherwise it falls
     * back to what the notification listener captured, so older history is invisible until access
     * is granted. OTP codes are kept: reading a one-time message is an explicit use case.
     */
    private fun readSms(args: JSONObject): ActionResult {
        val contact = args.optString("contact").trim()
        val query = args.optString("query").trim()
        val limit = if (args.has("limit")) args.optInt("limit", 0) else 10
        if (contact.length > SmsInbox.MAX_FROM_CHARS) {
            return ActionResult(false, "SMS contact filter can be at most ${SmsInbox.MAX_FROM_CHARS} characters.")
        }
        if (query.length > 100) {
            return ActionResult(false, "SMS search can be at most 100 characters.")
        }
        if (limit !in 1..30) {
            return ActionResult(false, "SMS limit must be between 1 and 30.")
        }
        val inboxAccess = SmsInboxReader.hasAccess(context)
        if (!inboxAccess && CapabilityState.notificationAccess(context)) {
            // Refresh from the notifications on screen: the fallback only knows what they carry.
            JudeNotificationListener.seedSmsNow()
        }
        val all = if (inboxAccess) SmsInboxReader.recent(context) else SmsMessageStore.all(context)
        val source = if (inboxAccess) "inbox" else "notifications"
        val conversations = JSONArray()
        for (conversation in SmsInbox.conversations(all)) {
            conversations.put(
                JSONObject()
                    .put("from", conversation.from)
                    .put("lastAt", conversation.lastAt)
                    .put("time", smsTime(conversation.lastAt))
                    .put("count", conversation.count),
            )
        }
        val base = JSONObject()
            .put("messages", JSONArray())
            .put("conversations", conversations)
            .put("matched", 0)
            .put("total", 0)
            .put("source", source)
        if (!inboxAccess) {
            base.put(
                "note",
                "SMS inbox access is not granted. This only includes texts captured from " +
                    "notifications while notification access was on; older inbox history is " +
                    "invisible. Grant READ_SMS with Shizuku or adb to read the inbox.",
            )
        }
        if (all.isEmpty()) {
            val summary = if (inboxAccess) {
                "The SMS inbox has no readable texts."
            } else {
                "SMS inbox access is not granted, and no texts have been captured from " +
                    "notifications. Jude cannot read inbox history without SMS access."
            }
            return ActionResult(true, summary, base)
        }
        val matched = SmsInbox.filter(all, contact, query)
        val messages = JSONArray()
        for (message in matched.take(limit)) {
            messages.put(
                JSONObject()
                    .put("from", message.from)
                    .put("text", message.text)
                    .put("at", message.at)
                    .put("time", smsTime(message.at)),
            )
        }
        val label = if (inboxAccess) "inbox texts" else "captured texts"
        val filtered = contact.isNotEmpty() || query.isNotEmpty()
        val limitation = if (inboxAccess) "" else " SMS inbox access is not granted, so older texts are invisible."
        val summary = when {
            matched.isNotEmpty() && matched.size > messages.length() ->
                "Showing ${messages.length()} of ${matched.size} " +
                    (if (filtered) "matching " else "") +
                    "${if (inboxAccess) "inbox" else "captured"} " +
                    "text${if (matched.size == 1) "" else "s"}, newest first.$limitation"
            matched.isNotEmpty() ->
                "Found ${matched.size} ${if (filtered) "matching " else ""}" +
                    "text${if (matched.size == 1) "" else "s"}, newest first.$limitation"
            contact.isNotEmpty() && query.isNotEmpty() -> "No $label match that contact and keyword."
            contact.isNotEmpty() -> "No $label from ${ActionCopy.clip(contact, 60)}."
            else -> "No $label contain ${ActionCopy.clip(query, 60)}."
        }
        base.put("messages", messages)
            .put("matched", matched.size)
            .put("shown", messages.length())
            .put("total", all.size)
        return ActionResult(true, summary, base)
    }

    private fun smsTime(at: Long): String =
        if (at <= 0L) "" else SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(at))

    private fun composeSms(args: JSONObject): ActionResult {
        val body = args.optString("body").trim()
        if (body.length > 2000) {
            return ActionResult(false, "Message body can be at most 2000 characters.")
        }
        val name = args.optString("name").trim()
        val number = args.optString("number").trim()
        var recipient = ""
        if (name.isNotBlank() || number.isNotBlank()) {
            when (val resolved = resolveRecipient(name, number)) {
                is Recipient.Failed -> return ActionResult(false, resolved.message)
                is Recipient.Ambiguous -> return ambiguousRecipient("message", resolved.candidates)
                is Recipient.One -> recipient = resolved.number
            }
        }
        val uri = Uri.parse("smsto:" + dialableNumber(recipient))
        val intent = Intent(Intent.ACTION_SENDTO, uri)
            .putExtra("sms_body", body)
        return launch(intent, "Opened the message composer.", {
            JSONObject().put("number", recipient).put("hasBody", body.isNotEmpty())
        })
    }

    private fun composeEmail(args: JSONObject): ActionResult {
        val to = args.optString("to").trim()
        if (to.isEmpty() || to.length > 254 || !to.contains("@")) {
            return ActionResult(false, "A valid email address is required.")
        }
        val subject = args.optString("subject").trim()
        val body = args.optString("body").trim()
        if (subject.length > 200) return ActionResult(false, "Email subject can be at most 200 characters.")
        if (body.length > 2000) return ActionResult(false, "Email body can be at most 2000 characters.")
        val uri = Uri.parse(
            "mailto:" + Uri.encode(to) +
                "?subject=" + Uri.encode(subject) +
                "&body=" + Uri.encode(body),
        )
        return launch(Intent(Intent.ACTION_SENDTO, uri), "Opened the email composer.", {
            JSONObject()
                .put("to", to)
                .put("hasSubject", subject.isNotEmpty())
                .put("hasBody", body.isNotEmpty())
        })
    }

    private fun openMaps(args: JSONObject): ActionResult {
        val query = args.optString("query").trim()
        if (query.isEmpty() || query.length > 200) {
            return ActionResult(false, "A map search or destination needs 1 to 200 characters.")
        }
        val navigate = args.optBoolean("navigate", false)
        val mode = args.optString("mode", "driving").trim().lowercase(Locale.US).ifEmpty { "driving" }
        if (navigate && mode !in mapModes) {
            return ActionResult(false, "Travel mode must be driving, walking, cycling, or transit.")
        }
        val data = JSONObject().put("query", query)
        if (!navigate) {
            val uri = Uri.parse("geo:0,0?q=" + Uri.encode(query))
            return launch(Intent(Intent.ACTION_VIEW, uri), "Opened maps for \"$query\".", { data })
        }
        data.put("navigate", true).put("mode", mode)
        return launch(navigationIntents(query, mode), "Opened $mode navigation to \"$query\".", { data })
    }

    /**
     * Navigation intents in preference order. `google.navigation:` starts turn-by-turn driving or
     * walking navigation in Google Maps directly; the directions URL covers transit and the case
     * where Maps is not installed and another maps app or browser has to handle the route.
     */
    private fun navigationIntents(query: String, mode: String): List<Intent> {
        val encoded = Uri.encode(query)
        val intents = ArrayList<Intent>(3)
        val appMode = when (mode) {
            "driving" -> "d"
            "walking" -> "w"
            "cycling" -> "b"
            else -> null
        }
        if (appMode != null) {
            val uri = Uri.parse("google.navigation:q=$encoded&mode=$appMode")
            intents.add(Intent(Intent.ACTION_VIEW, uri).setPackage(GOOGLE_MAPS_PACKAGE))
        }
        val travelMode = when (mode) {
            "walking" -> "walking"
            "cycling" -> "bicycling"
            "transit" -> "transit"
            else -> "driving"
        }
        val route = Uri.parse(
            "https://www.google.com/maps/dir/?api=1&destination=$encoded" +
                "&travelmode=$travelMode&dir_action=navigate",
        )
        intents.add(Intent(Intent.ACTION_VIEW, route).setPackage(GOOGLE_MAPS_PACKAGE))
        // If Google Maps is missing or disabled, let any maps app or browser open the route.
        intents.add(Intent(Intent.ACTION_VIEW, route))
        return intents
    }

    private fun ambiguousRecipient(verb: String, candidates: List<Pair<String, String>>): ActionResult {
        val array = JSONArray()
        for ((name, number) in candidates) {
            array.put(JSONObject().put("name", name).put("number", number))
        }
        val names = candidates.joinToString(", ") { "${it.first} (${it.second})" }
        return ActionResult(
            false,
            "Several contacts match that $verb request: $names. Ask which one the user meant.",
            JSONObject().put("candidates", array),
        )
    }

    // ---------------------------------------------------------------- location

    /**
     * Where the phone is: the freshest last-known fix, or one fresh fix when that is stale, plus a
     * reverse-geocoded address. Runs on the action worker and bounds every wait, so a slow GPS or
     * geocoder cannot hang the MCP call.
     */
    private fun location(args: JSONObject): ActionResult {
        val highAccuracy = args.optBoolean("high_accuracy", false)
        if (!CapabilityState.locationGranted(context)) return locationPermissionMissing()
        val manager = context.getSystemService(LocationManager::class.java)
            ?: return ActionResult(
                false,
                "Location service is not available on this phone.",
                JSONObject().put("available", false),
            )
        val enabled = try {
            manager.getProviders(true)
        } catch (e: SecurityException) {
            return locationPermissionMissing()
        } catch (e: Exception) {
            return ActionResult(
                false,
                "Could not read the location providers: ${e.message}",
                JSONObject().put("available", false),
            )
        }
        if (enabled.isEmpty()) {
            return ActionResult(
                false,
                "Location is turned off. Turn it on in Android settings, then try again.",
                JSONObject().put("available", false).put("locationEnabled", false),
            )
        }
        // Approximate permission cannot use GPS; network and passive providers still answer.
        val usable = if (CapabilityState.fineLocationGranted(context)) {
            enabled
        } else {
            enabled.filterNot { it.equals(LocationManager.GPS_PROVIDER, ignoreCase = true) }
        }
        if (usable.isEmpty()) {
            return ActionResult(
                false,
                "Precise location is not granted, and no approximate provider is enabled. " +
                    "Open Jude settings, Actions, Access, and allow precise location.",
                JSONObject().put("available", false).put("permission", true).put("precise", false),
            )
        }
        val providers = LocationReport.orderedProviders(usable, highAccuracy)
        val lastKnown = ArrayList<LocationReport.Candidate>()
        for (provider in providers) {
            val last = try {
                manager.getLastKnownLocation(provider)
            } catch (e: SecurityException) {
                return locationPermissionMissing()
            } catch (e: Exception) {
                null
            }
            if (last != null && last.time > 0L) lastKnown.add(last.toCandidate(provider))
        }

        val now = System.currentTimeMillis()
        var chosen = LocationReport.chooseLastKnown(lastKnown, highAccuracy)
        var fromFreshRequest = false
        val previous = chosen
        val previousAge = previous?.let { LocationReport.fixAgeMs(it.timeMs, now) }
        if (previous == null || (previousAge != null && LocationReport.needsFreshFix(previousAge))) {
            val requestedProvider = providers.first()
            val fresh = requestSingleFix(
                manager,
                requestedProvider,
                LocationReport.FRESH_FIX_TIMEOUT_MS,
            )
            if (fresh != null && fresh.time > 0L) {
                val candidate = fresh.toCandidate(requestedProvider)
                if (previous == null || candidate.timeMs > previous.timeMs) {
                    chosen = candidate
                    fromFreshRequest = true
                }
            }
        }

        val best = chosen ?: return ActionResult(
            false,
            "Location is unavailable: no fix from ${providers.joinToString(", ")}. " +
                "Move somewhere with a clearer view of the sky or check that Location is on, then try again.",
            JSONObject()
                .put("available", false)
                .put("highAccuracy", highAccuracy)
                .put("providers", JSONArray(providers)),
        )

        val ageMs = LocationReport.fixAgeMs(best.timeMs, System.currentTimeMillis())
        val address = reverseGeocode(best.latitude, best.longitude)
        val fix = LocationReport.Fix(
            latitude = best.latitude,
            longitude = best.longitude,
            accuracyMetres = best.accuracyMetres,
            provider = best.provider,
            ageMs = ageMs,
            address = address,
        )
        val data = JSONObject()
            .put("available", true)
            .put("latitude", LocationReport.roundedCoordinate(best.latitude))
            .put("longitude", LocationReport.roundedCoordinate(best.longitude))
            .put(
                "accuracyMeters",
                if (best.accuracyMetres > 0f) best.accuracyMetres.roundToInt() else JSONObject.NULL,
            )
            .put("provider", LocationReport.providerLabel(best.provider))
            .put("fixAgeSeconds", ageMs / 1_000L)
            .put("fixTime", best.timeMs)
            .put("fresh", LocationReport.isFresh(ageMs))
            .put("fromFreshRequest", fromFreshRequest)
            .put("address", address ?: JSONObject.NULL)
            .put("addressAvailable", address != null)
            .put("highAccuracy", highAccuracy)
        return ActionResult(true, LocationReport.describe(fix), data)
    }

    private fun locationPermissionMissing(): ActionResult = ActionResult(
        false,
        "Location permission is missing. Open Jude settings, Actions, Access, and grant Location.",
        JSONObject().put("available", false).put("permission", false),
    )

    private fun Location.toCandidate(fallbackProvider: String): LocationReport.Candidate =
        LocationReport.Candidate(
            latitude = latitude,
            longitude = longitude,
            accuracyMetres = if (hasAccuracy()) accuracy else 0f,
            timeMs = time,
            provider = provider?.takeIf { it.isNotBlank() } ?: fallbackProvider,
        )

    /**
     * One bounded update from one provider. Cancelling the signal in `finally` makes the request
     * stop even when the callback never answers.
     */
    private fun requestSingleFix(
        manager: LocationManager,
        provider: String,
        timeoutMs: Long,
    ): Location? {
        val signal = CancellationSignal()
        val latch = CountDownLatch(1)
        val result = AtomicReference<Location?>(null)
        val executor = Executors.newSingleThreadExecutor()
        return try {
            manager.getCurrentLocation(provider, signal, executor) { location ->
                result.set(location)
                latch.countDown()
            }
            if (latch.await(timeoutMs, TimeUnit.MILLISECONDS)) result.get() else null
        } catch (e: SecurityException) {
            null
        } catch (e: Exception) {
            null
        } finally {
            signal.cancel()
            executor.shutdownNow()
        }
    }

    /**
     * Street address for the fix. Geocoding is best-effort: a missing service, a network failure,
     * or a slow provider returns null and never fails the action.
     */
    private fun reverseGeocode(latitude: Double, longitude: Double): String? {
        if (!Geocoder.isPresent()) return null
        val geocoder = try {
            Geocoder(context, Locale.getDefault())
        } catch (e: Exception) {
            return null
        }
        val latch = CountDownLatch(1)
        val result = AtomicReference<List<Address>?>(null)
        return try {
            geocoder.getFromLocation(latitude, longitude, 1) { addresses ->
                result.set(addresses)
                latch.countDown()
            }
            if (latch.await(GEOCODE_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
                result.get()?.firstOrNull()?.let { addressText(it) }
            } else {
                null
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun addressText(address: Address): String? {
        val line = address.getAddressLine(0)?.trim().orEmpty()
        if (line.isNotEmpty()) return line
        val parts = listOfNotNull(
            address.thoroughfare,
            address.locality,
            address.adminArea,
            address.countryName,
        ).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        return parts.joinToString(", ").ifEmpty { null }
    }
    // ---------------------------------------------------------------- calendar

    /**
     * Reads the phone's own calendar provider through [CalendarReader]. The bridge already runs
     * actions on its worker thread, so this blocking provider query never touches the main thread.
     * Read-only: no event is created or changed here.
     */
    private fun calendarEvents(args: JSONObject): ActionResult {
        val zone = ZoneId.systemDefault()
        val limitArg = if (args.has("limit")) args.optInt("limit", 0) else null
        val request = when (
            val parsed = CalendarEvents.window(
                startArg = args.optString("start"),
                endArg = args.optString("end"),
                limitArg = limitArg,
                now = System.currentTimeMillis(),
                zone = zone,
            )
        ) {
            is CalendarEvents.WindowResult.Invalid -> return ActionResult(false, parsed.message)
            is CalendarEvents.WindowResult.Ok -> parsed.window
        }
        val query = args.optString("query").trim()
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
        val data = JSONObject()
            .put("events", JSONArray())
            .put("count", 0)
            .put("matched", 0)
            .put("calendars", calendars)
            .put("timezone", zone.id)
            .put("windowStart", CalendarEvents.isoText(request.start, zone))
            .put("windowEnd", CalendarEvents.isoText(request.end, zone))
            .put("windowStartAt", request.start)
            .put("windowEndAt", request.end)
            .put("truncated", false)

        if (calendars == 0) {
            return ActionResult(
                true,
                "No calendars are set up on this phone, so there is nothing to read. " +
                    "Add an account in the Calendar app.",
                data,
            )
        }

        val selected = CalendarEvents.select(
            rows = rows,
            query = query,
            includeDeclined = args.optBoolean("include_declined", false),
            limit = request.limit,
        )
        val events = JSONArray()
        for (event in selected.events) events.put(calendarEventJson(event, zone))
        val truncated = selected.truncated || rows.size >= CalendarEvents.MAX_ROWS
        data.put("events", events)
            .put("count", selected.events.size)
            .put("matched", selected.matched)
            .put("truncated", truncated)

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

    private fun calendarEventJson(event: CalendarEvent, zone: ZoneId): JSONObject = JSONObject()
        .put("title", event.title)
        .put("start", CalendarEvents.startText(event, zone))
        .put("end", CalendarEvents.endText(event, zone))
        .put("startAt", event.begin)
        .put("endAt", event.end)
        .put("allDay", event.allDay)
        .put("location", event.location)
        .put("calendar", event.calendar)
        .put("organizer", event.organizer)
        .put("selfStatus", CalendarEvents.statusLabel(event.selfStatus))

    private fun calendarAccessHint(): String =
        "Calendar access is missing. Grant Calendar in Action permissions, then try again."

    // ----------------------------------------------------------------- spotify

    private fun spotifyStatus(): ActionResult {
        val data = JSONObject()
            .put("configured", SpotifyAuth.configured())
            .put("authenticated", SpotifyAuth.isConnected(context))
            .put("activeDevice", JSONObject.NULL)
            .put("track", "")
            .put("artist", "")
            .put("album", "")
            .put("uri", "")
            .put("playing", false)
        if (!SpotifyAuth.configured()) {
            return ActionResult(
                true,
                "${SpotifyAuth.notConfiguredMessage()} Spotify search can still open the app.",
                data,
            )
        }
        if (!SpotifyAuth.isConnected(context)) {
            return ActionResult(true, SpotifyAuth.notConnectedMessage(), data)
        }
        return try {
            val playback = SpotifyApi.playback(context)
            if (playback == null) {
                return ActionResult(
                    true,
                    "Spotify is connected, but no device is active. Open Spotify on the phone once, then try again.",
                    data,
                )
            }
            data.put("playing", playback.playing)
            data.put("track", playback.track)
            data.put("artist", playback.artist)
            data.put("album", playback.album)
            data.put("uri", playback.uri)
            if (playback.deviceName.isNotBlank() || playback.deviceType.isNotBlank()) {
                data.put(
                    "activeDevice",
                    JSONObject()
                        .put("id", playback.deviceId)
                        .put("name", playback.deviceName)
                        .put("type", playback.deviceType)
                        .put("volumePercent", playback.deviceVolume),
                )
            }
            ActionResult(true, describePlayback(playback), data)
        } catch (e: SpotifyApi.ApiException) {
            ActionResult(false, e.message ?: "Spotify status failed.", data)
        }
    }

    private fun spotifySearch(args: JSONObject): ActionResult {
        val query = args.optString("query").trim()
        if (query.isEmpty() || query.length > 200) {
            return ActionResult(false, "Spotify search needs 1 to 200 characters.")
        }
        val type = args.optString("type", "track").trim().lowercase(Locale.US).ifEmpty { "track" }
        if (type !in setOf("track", "album", "artist", "playlist")) {
            return ActionResult(false, "Spotify search type must be track, album, artist, or playlist.")
        }
        val limit = if (args.has("limit")) args.optInt("limit", 0) else 5
        if (limit !in 1..10) {
            return ActionResult(false, "Spotify search limit must be between 1 and 10.")
        }
        if (!SpotifyAuth.configured() || !SpotifyAuth.isConnected(context)) {
            return openSpotifySearch(
                query,
                note = if (!SpotifyAuth.configured()) {
                    "Spotify is not configured, so pick a result in the app."
                } else {
                    "Spotify is not connected, so pick a result in the app."
                },
            )
        }
        return try {
            val hits = SpotifyApi.search(context, query, type, limit)
            val results = JSONArray()
            for (hit in hits) results.put(hitJson(hit))
            val noun = if (hits.size == 1) type else "${type}s"
            ActionResult(
                true,
                if (hits.isEmpty()) {
                    "No Spotify $noun found for \"$query\"."
                } else {
                    "Found ${hits.size} Spotify $noun for \"$query\"."
                },
                JSONObject()
                    .put("configured", true)
                    .put("authenticated", true)
                    .put("query", query)
                    .put("type", type)
                    .put("count", hits.size)
                    .put("results", results),
            )
        } catch (e: SpotifyApi.ApiException) {
            ActionResult(false, e.message ?: "Spotify search failed.")
        }
    }

    private fun spotifyPlay(args: JSONObject): ActionResult {
        spotifyReady()?.let { return it }
        val query = args.optString("query").trim()
        val requestedUri = args.optString("uri").trim()
        if (query.isEmpty() && requestedUri.isEmpty()) {
            return ActionResult(false, "A Spotify search query or a Spotify URI is required.")
        }
        if (query.length > 200) {
            return ActionResult(false, "Spotify search needs 1 to 200 characters.")
        }
        if (requestedUri.length > 300 || (requestedUri.isNotEmpty() && !requestedUri.startsWith("spotify:"))) {
            return ActionResult(false, "That does not look like a Spotify URI.")
        }
        return try {
            val uri: String
            val type: String
            val expectedName: String
            if (requestedUri.isNotEmpty()) {
                uri = requestedUri
                type = uri.removePrefix("spotify:").substringBefore(":").ifEmpty { "track" }
                expectedName = ""
            } else {
                val hit = SpotifyApi.searchTop(context, query)
                    ?: return ActionResult(
                        false,
                        "No Spotify track, album, or artist matches \"$query\".",
                    )
                uri = hit.uri
                type = hit.type
                expectedName = hit.name
            }
            val isContext = type != "track" && type != "episode"
            SpotifyApi.play(context, uri, isContext)
            val playback = SpotifyApi.awaitPlayback(context, attempts = 3) { state ->
                state != null && state.playing &&
                    (
                        state.uri == uri ||
                            state.contextUri == uri ||
                            (!isContext && expectedName.isNotBlank() &&
                                state.track.equals(expectedName, ignoreCase = true))
                        )
            }
            val verified = playback != null && playback.playing &&
                (
                    playback.uri == uri ||
                        playback.contextUri == uri ||
                        (!isContext && expectedName.isNotBlank() &&
                            playback.track.equals(expectedName, ignoreCase = true))
                    )
            val data = playbackData(playback)
                .put("requestedUri", uri)
                .put("requestedType", type)
                .put("verified", verified)
            when {
                verified -> ActionResult(true, describePlayback(playback!!), data)
                playback == null -> ActionResult(
                    false,
                    "Spotify accepted the play command, but no active device reports playback.",
                    data,
                )
                playback.playing -> ActionResult(
                    false,
                    "Spotify is playing \"${playback.track}\" instead of the requested item.",
                    data,
                )
                else -> ActionResult(
                    false,
                    "Spotify accepted the play command, but reports \"${playback.track}\" as paused.",
                    data,
                )
            }
        } catch (e: SpotifyApi.ApiException) {
            ActionResult(false, e.message ?: "Spotify playback failed.")
        }
    }

    private fun spotifyTransport(action: String): ActionResult {
        spotifyReady()?.let { return it }
        return try {
            val current = if (action == "pause" || action == "next" || action == "previous") {
                SpotifyApi.playback(context)
            } else {
                null
            }
            if (action == "pause" && current != null && !current.playing) {
                return ActionResult(
                    true,
                    if (current.track.isBlank()) "Spotify is already paused." else "Spotify is already paused on \"${current.track}\".",
                    playbackData(current).put("action", action).put("verified", true),
                )
            }
            if ((action == "next" || action == "previous") && current?.contextUri.isNullOrBlank()) {
                return ActionResult(
                    false,
                    "Spotify is playing a single track. Open an album or playlist to ${if (action == "next") "skip" else "go back"}.",
                )
            }
            val before = if (action == "pause") null else current
            when (action) {
                "pause" -> SpotifyApi.pause(context)
                "next" -> SpotifyApi.next(context)
                "previous" -> SpotifyApi.previous(context)
                else -> return ActionResult(false, "Unknown Spotify transport action.")
            }
            val after = SpotifyApi.awaitPlayback(context, attempts = 3) { state ->
                when (action) {
                    "pause" -> state != null && !state.playing
                    else -> state != null && (before == null || state.uri != before.uri)
                }
            }
            val data = playbackData(after).put("action", action)
            when (action) {
                "pause" -> when {
                    after == null -> ActionResult(
                        false,
                        "Spotify accepted pause, but no active device reports its state.",
                        data.put("verified", false),
                    )
                    !after.playing -> ActionResult(
                        true,
                        if (after.track.isBlank()) "Paused Spotify." else "Paused \"${after.track}\".",
                        data.put("verified", true),
                    )
                    else -> ActionResult(
                        false,
                        "Spotify still reports \"${after.track}\" as playing.",
                        data.put("verified", false),
                    )
                }
                else -> {
                    val verified = after != null && (before == null || after.uri != before.uri)
                    val verb = if (action == "next") "Skipped" else "Went back"
                    when {
                        after == null -> ActionResult(
                            false,
                            "Spotify accepted the $action command, but no active device reports its state.",
                            data.put("verified", false),
                        )
                        verified -> ActionResult(
                            true,
                            if (after.track.isBlank()) {
                                "Spotify $verb."
                            } else {
                                "$verb to \"${after.track}\"${byArtist(after)}."
                            },
                            data.put("verified", true),
                        )
                        else -> ActionResult(
                            false,
                            "Spotify accepted the $action command, but still reports \"${after.track}\".",
                            data.put("verified", false),
                        )
                    }
                }
            }
        } catch (e: SpotifyApi.ApiException) {
            ActionResult(false, e.message ?: "Spotify control failed.")
        }
    }

    private fun spotifyOpen(args: JSONObject): ActionResult {
        val query = args.optString("query").trim()
        if (query.isEmpty()) return openSpotifyApp()
        if (query.length > 200) {
            return ActionResult(false, "A Spotify search needs 1 to 200 characters.")
        }
        return openSpotifySearch(query, note = "")
    }

    /** Playback tools never fall back to the app: they either work or say exactly what is missing. */
    private fun spotifyReady(): ActionResult? = when {
        !SpotifyAuth.configured() -> ActionResult(false, SpotifyAuth.notConfiguredMessage())
        !SpotifyAuth.isConnected(context) -> ActionResult(false, SpotifyAuth.notConnectedMessage())
        else -> null
    }

    private fun openSpotifyApp(): ActionResult {
        val intent = context.packageManager.getLaunchIntentForPackage(SPOTIFY_PACKAGE)
            ?: Intent(Intent.ACTION_VIEW, Uri.parse("spotify:")).setPackage(SPOTIFY_PACKAGE)
        return startSpotifyIntent(
            intent,
            "Opened Spotify.",
            JSONObject().put("opened", true).put("package", SPOTIFY_PACKAGE),
        )
    }

    private fun openSpotifySearch(query: String, note: String): ActionResult {
        val uri = Uri.parse("spotify:search:" + Uri.encode(query))
        val intent = Intent(Intent.ACTION_VIEW, uri).setPackage(SPOTIFY_PACKAGE)
        val message = "Opened Spotify search for \"$query\"." + if (note.isBlank()) "" else " $note"
        return startSpotifyIntent(
            intent,
            message,
            JSONObject()
                .put("opened", true)
                .put("query", query)
                .put("configured", SpotifyAuth.configured())
                .put("authenticated", SpotifyAuth.isConnected(context)),
        )
    }

    private fun startSpotifyIntent(
        intent: Intent,
        successMessage: String,
        data: JSONObject,
    ): ActionResult {
        if (!AppVisibility.visible) {
            return ActionResult(
                false,
                "That needs Jude open on screen. Android blocks background app launches.",
            )
        }
        return try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            ActionResult(true, successMessage, data)
        } catch (e: ActivityNotFoundException) {
            ActionResult(false, "Spotify is not installed on this phone.", data.put("opened", false))
        } catch (e: SecurityException) {
            ActionResult(false, "Android blocked opening Spotify: ${e.message}")
        } catch (e: Exception) {
            ActionResult(false, "Could not open Spotify: ${e.message}")
        }
    }

    private fun playbackData(playback: SpotifyApi.Playback?): JSONObject {
        val data = JSONObject()
            .put("playing", playback?.playing ?: false)
            .put("track", playback?.track.orEmpty())
            .put("artist", playback?.artist.orEmpty())
            .put("album", playback?.album.orEmpty())
            .put("uri", playback?.uri.orEmpty())
        if (playback != null && (playback.deviceName.isNotBlank() || playback.deviceType.isNotBlank())) {
            data.put(
                "activeDevice",
                JSONObject()
                    .put("id", playback.deviceId)
                    .put("name", playback.deviceName)
                    .put("type", playback.deviceType)
                    .put("volumePercent", playback.deviceVolume),
            )
        } else {
            data.put("activeDevice", JSONObject.NULL)
        }
        return data
    }

    private fun describePlayback(playback: SpotifyApi.Playback): String {
        val on = if (playback.deviceName.isBlank()) "" else " on ${playback.deviceName}"
        val title = when {
            playback.track.isNotBlank() -> "\"${playback.track}\"${byArtist(playback)}"
            playback.album.isNotBlank() -> "\"${playback.album}\""
            else -> "Spotify"
        }
        return if (playback.playing) {
            "Playing $title$on."
        } else {
            "Spotify is connected. $title is paused$on."
        }
    }

    private fun byArtist(playback: SpotifyApi.Playback): String =
        if (playback.artist.isBlank()) "" else " by ${playback.artist}"

    private fun hitJson(hit: SpotifyApi.Hit): JSONObject = JSONObject()
        .put("type", hit.type)
        .put("name", hit.name)
        .put("artist", hit.artist)
        .put("album", hit.album)
        .put("uri", hit.uri)
        .put("id", hit.id)

    // ------------------------------------------------------------------ status


    private fun deviceStatus(): ActionResult {
        val data = JSONObject()
        data.put(
            "time",
            SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()),
        )
        data.put("timezone", TimeZone.getDefault().id)

        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        if (battery != null) {
            val level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            val percent = if (level >= 0 && scale > 0) (level * 100f / scale).roundToInt() else -1
            val status = battery.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
            data.put("batteryPercent", percent)
            data.put("charging", charging)
        }

        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val network = connectivity?.let { manager ->
            val caps = manager.getNetworkCapabilities(manager.activeNetwork)
            val transport = when {
                caps == null -> "offline"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "vpn"
                else -> "other"
            }
            JSONObject()
                .put("transport", transport)
                .put(
                    "validated",
                    caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) ?: false,
                )
        }
        if (network != null) data.put("network", network)

        val audio = context.getSystemService(AudioManager::class.java)
        if (audio != null) {
            val volumes = JSONObject()
            for ((name, stream) in listOf(
                "media" to AudioManager.STREAM_MUSIC,
                "ring" to AudioManager.STREAM_RING,
                "alarm" to AudioManager.STREAM_ALARM,
                "notification" to AudioManager.STREAM_NOTIFICATION,
            )) {
                val max = audio.getStreamMaxVolume(stream)
                val current = audio.getStreamVolume(stream)
                volumes.put(name, if (max > 0) (current * 100f / max).roundToInt() else 0)
            }
            data.put("volumes", volumes)
            data.put(
                "ringerMode",
                when (audio.ringerMode) {
                    AudioManager.RINGER_MODE_SILENT -> "silent"
                    AudioManager.RINGER_MODE_VIBRATE -> "vibrate"
                    else -> "normal"
                },
            )
        }

        val notifications = context.getSystemService(NotificationManager::class.java)
        if (notifications != null) {
            val access = notifications.isNotificationPolicyAccessGranted
            data.put("dndAccess", access)
            if (access) {
                data.put("dnd", dndMode(notifications.currentInterruptionFilter))
            }
        }
        data.put("notificationAccess", CapabilityState.notificationAccess(context))
        data.put("contactsAccess", CapabilityState.contactsGranted(context))
        data.put("callAccess", CapabilityState.callGranted(context))

        val power = context.getSystemService(PowerManager::class.java)
        data.put("screenOn", power?.isInteractive ?: true)
        data.put("device", "${Build.MANUFACTURER} ${Build.MODEL}".trim())
        data.put("androidVersion", Build.VERSION.RELEASE)
        data.put("sdkInt", Build.VERSION.SDK_INT)
        data.put("appVersion", BuildConfig.VERSION_NAME)
        data.put("appVersionCode", BuildConfig.VERSION_CODE)
        data.put("locale", Locale.getDefault().toLanguageTag())
        data.put("actionsEnabled", ActionSettings.actionsEnabled(context))
        data.put("backgroundBridge", ActionSettings.backgroundEnabled(context))
        data.put("reminders", reminders.all().size)

        val batteryText = data.optInt("batteryPercent", -1)
            .let { if (it >= 0) "$it% battery" else "battery unknown" }
        val charging = if (data.optBoolean("charging", false)) " (charging)" else ""
        val transport = data.optJSONObject("network")?.optString("transport") ?: "offline"
        val media = data.optJSONObject("volumes")?.optInt("media", -1) ?: -1
        return ActionResult(
            true,
            "It is ${data.optString("time")}, $batteryText$charging, $transport, media volume $media%.",
            data,
        )
    }

    companion object {
        private const val SPOTIFY_PACKAGE = "com.spotify.music"
        private const val GOOGLE_MAPS_PACKAGE = "com.google.android.apps.maps"
        private const val GEOCODE_TIMEOUT_MS = 4_000L
        private val mapModes = setOf("driving", "walking", "cycling", "transit")
    }
}

// One-time codes are never surfaced verbatim when the notification says it is a code.
private val otpHint = Regex("(?i)\\b(otp|one[- ]time|verification|verify|code|kód|kódot|jelszó)\\b")
private val otpCode = Regex("\\b\\d{4,8}\\b")
