package dev.jude.assistant

import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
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
            "device_status" -> deviceStatus()
            "list_reminders" -> listReminders()
            "cancel_reminder" -> cancelReminder(args)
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
        if (title.isEmpty() || title.length > 80) {
            return done(confirmationResult(false, "Confirmation title must be 1 to 80 characters."))
        }
        if (message.isEmpty() || message.length > 300) {
            return done(confirmationResult(false, "Confirmation message must be 1 to 300 characters."))
        }
        val shown = ConfirmationGate.request(title, message) { allowed ->
            done(
                ActionResult(
                    true,
                    if (allowed) "The user allowed it." else "The user cancelled or did not answer.",
                    JSONObject().put("allowed", allowed),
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

    private fun launch(
        intent: Intent,
        successMessage: String,
        data: () -> JSONObject,
    ): ActionResult {
        if (!AppVisibility.visible) {
            return ActionResult(
                false,
                "That needs Jude open on screen. Android blocks background app launches.",
            )
        }
        return try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            ActionResult(true, successMessage, data())
        } catch (e: ActivityNotFoundException) {
            ActionResult(false, "No app on the phone can handle that action.")
        } catch (e: SecurityException) {
            ActionResult(false, "Android blocked that action: ${e.message}")
        } catch (e: Exception) {
            ActionResult(false, "Could not start the action: ${e.message}")
        }
    }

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
                data.put(
                    "dnd",
                    when (notifications.currentInterruptionFilter) {
                        NotificationManager.INTERRUPTION_FILTER_ALL -> "off"
                        NotificationManager.INTERRUPTION_FILTER_PRIORITY -> "priority"
                        NotificationManager.INTERRUPTION_FILTER_ALARMS -> "alarms"
                        NotificationManager.INTERRUPTION_FILTER_NONE -> "total"
                        else -> "unknown"
                    },
                )
            }
        }

        val power = context.getSystemService(PowerManager::class.java)
        data.put("screenOn", power?.isInteractive ?: true)
        data.put("device", "${Build.MANUFACTURER} ${Build.MODEL}".trim())
        data.put("appVersion", BuildConfig.VERSION_NAME)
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
}
