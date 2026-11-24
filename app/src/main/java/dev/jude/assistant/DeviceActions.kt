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
import android.media.AudioManager
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.service.notification.StatusBarNotification
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

/** Result of one phone action. `payload` is optional structured detail for the agent. */
data class ActionResult(val ok: Boolean, val message: String, val payload: ToolResult? = null)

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
        val action = PhoneAction.fromId(tool)
            ?: return ActionResult(false, "Unknown action: $tool")
        val typed = ToolPayloads.args(tool, args)
        return when (action) {
            PhoneAction.SET_TIMER -> setTimer(typed as? TimerArgsData ?: TimerArgsData())
            PhoneAction.SET_ALARM -> setAlarm(typed as? AlarmArgsData ?: AlarmArgsData())
            PhoneAction.CONTROL_TORCH -> controlTorch(typed as? TorchArgsData ?: TorchArgsData())
            PhoneAction.SET_VOLUME -> setVolume(typed as? VolumeArgsData ?: VolumeArgsData())
            PhoneAction.OPEN_APP -> openApp(typed as? OpenAppArgsData ?: OpenAppArgsData())
            PhoneAction.OPEN_URL -> openUrl(typed as? OpenUrlArgsData ?: OpenUrlArgsData())
            PhoneAction.DEVICE_STATUS -> deviceStatus()
            PhoneAction.LIST_REMINDERS -> listReminders()
            PhoneAction.CANCEL_REMINDER ->
                cancelReminder(typed as? CancelReminderArgsData ?: CancelReminderArgsData())
            PhoneAction.LIST_NOTIFICATIONS ->
                listNotifications(typed as? ListNotificationsArgsData ?: ListNotificationsArgsData())
            PhoneAction.READ_SMS -> readSms(typed as? ReadSmsArgsData ?: ReadSmsArgsData())
            PhoneAction.DISMISS_NOTIFICATION ->
                dismissNotification(typed as? DismissNotificationArgsData ?: DismissNotificationArgsData())
            PhoneAction.MEDIA_STATUS -> mediaStatus()
            PhoneAction.MEDIA_CONTROL ->
                mediaControl(typed as? MediaControlArgsData ?: MediaControlArgsData())
            PhoneAction.SET_DND -> setDnd(typed as? SetDndArgsData ?: SetDndArgsData())
            PhoneAction.SEARCH_CONTACTS ->
                searchContacts(typed as? SearchContactsArgsData ?: SearchContactsArgsData())
            PhoneAction.CALL_CONTACT -> callContact(typed as? CallContactArgsData ?: CallContactArgsData())
            PhoneAction.COMPOSE_SMS -> composeSms(typed as? ComposeSmsArgsData ?: ComposeSmsArgsData())
            PhoneAction.COMPOSE_EMAIL -> composeEmail(typed as? ComposeEmailArgsData ?: ComposeEmailArgsData())
            PhoneAction.OPEN_MAPS -> openMaps(typed as? OpenMapsArgsData ?: OpenMapsArgsData())
            PhoneAction.SPOTIFY_STATUS -> spotifyStatus()
            PhoneAction.SPOTIFY_SEARCH ->
                spotifySearch(typed as? SpotifySearchArgsData ?: SpotifySearchArgsData())
            PhoneAction.SPOTIFY_PLAY -> spotifyPlay(typed as? SpotifyPlayArgsData ?: SpotifyPlayArgsData())
            PhoneAction.SPOTIFY_PAUSE -> spotifyTransport("pause")
            PhoneAction.SPOTIFY_NEXT -> spotifyTransport("next")
            PhoneAction.SPOTIFY_PREVIOUS -> spotifyTransport("previous")
            PhoneAction.SPOTIFY_OPEN -> spotifyOpen(typed as? SpotifyOpenArgsData ?: SpotifyOpenArgsData())
            PhoneAction.REQUEST_CONFIRMATION ->
                ActionResult(false, "Confirmation prompts must go through the bridge.")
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
        val confirmation = ToolPayloads.args("request_confirmation", args) as? ConfirmationArgsData
            ?: ConfirmationArgsData()
        val title = confirmation.title.trim()
        val message = confirmation.message.trim()
        val kind = confirmation.kind.trim()
        val note = confirmation.note.trim()
        val allowLabel = confirmation.allowLabel.trim()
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
        if (confirmation.fields.size > 8) {
            return done(confirmationResult(false, "A confirmation can show at most 8 fields."))
        }
        for (field in confirmation.fields) {
            val label = field.label.trim()
            val value = field.value.trim()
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
            done(
                ActionResult(
                    true,
                    if (allowed) {
                        "The user allowed \"$title\"."
                    } else {
                        "The user declined \"$title\" or did not answer."
                    },
                    ConfirmationResultData(
                        allowed = allowed,
                        title = title,
                        message = message,
                        kind = kind,
                        fields = fields.map { ToolField(it.label, it.value) },
                        note = note,
                        allowLabel = request.allowLabel,
                    ),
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
        ActionResult(false, message, ConfirmationResultData(allowed = allowed))

    // ------------------------------------------------------------------ timers

    private fun setTimer(args: TimerArgsData): ActionResult {
        val seconds = args.seconds
        if (seconds <= 0) return ActionResult(false, "Timer length must be at least one second.")
        if (seconds > 86400) return ActionResult(false, "Timers can run for at most 24 hours.")
        val label = args.label.trim().take(80)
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
            " Exact alarms are off for Jude, so it may fire a little late."
        } else {
            ""
        }
        return ActionResult(
            true,
            "Timer set for ${duration(seconds.toLong())}.$warning",
            TimerResultData(
                id = reminder.id,
                kind = "timer",
                triggerAt = reminder.triggerAt,
                exact = scheduled.exact,
                notifications = notificationsEnabled(),
            ),
        )
    }

    private fun setAlarm(args: AlarmArgsData): ActionResult {
        val hour = args.hour
        val minute = args.minute
        if (hour !in 0..23 || minute !in 0..59) {
            return ActionResult(false, "Alarm needs an hour from 0 to 23 and a minute from 0 to 59.")
        }
        val label = args.label.trim().take(80)
        val days = ArrayList<Int>()
        for (day in args.days) {
            if (day !in 1..7) return ActionResult(false, "Alarm days must be 1 (Sunday) to 7 (Saturday).")
            days.add(day)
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
            " Exact alarms are off for Jude, so it may fire a little late."
        } else {
            ""
        }
        return ActionResult(
            true,
            "Alarm set for $time.$repeat$warning",
            AlarmResultData(
                id = reminder.id,
                kind = "alarm",
                triggerAt = reminder.triggerAt,
                hour = hour,
                minute = minute,
                days = days,
                exact = scheduled.exact,
                notifications = notificationsEnabled(),
            ),
        )
    }

    private fun listReminders(): ActionResult {
        val all = reminders.all()
        if (all.isEmpty()) return ActionResult(true, "There are no timers or alarms.")
        val items = all.map { reminder ->
            ReminderItemData(
                id = reminder.id,
                kind = reminder.kind,
                triggerAt = reminder.triggerAt,
                at = formatReminderTime(reminder),
                label = reminder.label,
                days = reminder.days,
            )
        }
        return ActionResult(
            true,
            "You have ${all.size} reminder${if (all.size == 1) "" else "s"}.",
            RemindersResultData(items),
        )
    }

    private fun cancelReminder(args: CancelReminderArgsData): ActionResult {
        val id = args.id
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

    private fun controlTorch(args: TorchArgsData): ActionResult {
        val on = args.on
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
                TorchResultData(on = on),
            )
        } catch (e: Exception) {
            ActionResult(false, "Could not switch the flashlight: ${e.message}")
        }
    }

    // ------------------------------------------------------------------ volume

    private fun setVolume(args: VolumeArgsData): ActionResult {
        val name = args.stream.lowercase(Locale.US)
        val stream = when (name) {
            "media" -> AudioManager.STREAM_MUSIC
            "ring" -> AudioManager.STREAM_RING
            "alarm" -> AudioManager.STREAM_ALARM
            "notification" -> AudioManager.STREAM_NOTIFICATION
            else -> return ActionResult(false, "Stream must be media, ring, alarm, or notification.")
        }
        val percent = args.percent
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
                VolumeResultData(
                    stream = name,
                    requestedPercent = percent,
                    actualPercent = actualPercent,
                    verified = verified,
                ),
            )
        } catch (e: Exception) {
            ActionResult(false, "Could not change $name volume: ${e.message}")
        }
    }

    // ---------------------------------------------------------------- app / url

    private fun openApp(args: OpenAppArgsData): ActionResult {
        val query = args.name.trim()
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
        return ActionResult(
            false,
            "Several apps match \"$query\": $names. Ask which one the user meant.",
            AppChoicesResultData(distinct.map { it.label }),
        )
    }

    private fun launchApp(app: AppEntry): ActionResult {
        if (ActionSettings.isPackageBlocked(context, app.packageName)) {
            return ActionResult(
                false,
                "${app.label} is blocked in Jude settings, so I cannot open it.",
                AppBlockedResultData(packageName = app.packageName),
            )
        }
        val intent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setComponent(ComponentName(app.packageName, app.activityName))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return launch(intent, "Opening ${app.label}.", {
            AppOpenedResultData(packageName = app.packageName, label = app.label)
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

    private fun openUrl(args: OpenUrlArgsData): ActionResult {
        val raw = args.url.trim()
        if (raw.isEmpty()) return ActionResult(false, "URL is required.")
        val uri = Uri.parse(raw)
        val scheme = uri.scheme?.lowercase(Locale.US)
        if (scheme != "http" && scheme != "https") {
            return ActionResult(false, "Only http and https URLs can be opened.")
        }
        return launch(Intent(Intent.ACTION_VIEW, uri), "Opening the link.", {
            LinkResultData(url = raw)
        })
    }

    private fun launch(
        intent: Intent,
        successMessage: String,
        payload: () -> ToolResult,
    ): ActionResult = launch(listOf(intent), successMessage, payload)

    /** Tries each intent in order, skipping handlers the phone does not have. */
    private fun launch(
        intents: List<Intent>,
        successMessage: String,
        payload: () -> ToolResult,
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
                return ActionResult(true, successMessage, payload())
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

    private fun listNotifications(args: ListNotificationsArgsData): ActionResult {
        val limit = args.limit ?: 10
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
                NotificationsResultData(notifications = emptyList()),
            )
        }
        val sorted = active.sortedByDescending { it.postTime }.take(limit)
        val items = sorted.map { notificationJson(it) }
        return ActionResult(
            true,
            "You have ${active.size} active notification${if (active.size == 1) "" else "s"}.",
            NotificationsResultData(notifications = items, total = active.size),
        )
    }

    private fun notificationJson(notification: StatusBarNotification): NotificationItemData {
        val extras = notification.notification.extras
        val title = safeNotificationText(extras.getCharSequence(Notification.EXTRA_TITLE), 120)
        val body = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT)
        return NotificationItemData(
            key = notification.key,
            packageName = notification.packageName,
            app = appLabel(notification.packageName),
            title = title,
            text = safeNotificationText(body, 240),
            postedAt = notification.postTime,
            ongoing = notification.isOngoing,
            clearable = notification.isClearable,
        )
    }

    private fun dismissNotification(args: DismissNotificationArgsData): ActionResult {
        val key = args.key.trim()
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
            DismissedResultData(key = key, packageName = target.packageName, app = label),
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
                MediaStatusResultData(playing = false, controls = null),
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
            MediaStatusResultData(
                packageName = controller.packageName,
                app = label,
                title = title,
                artist = artist,
                album = album,
                playing = playing,
                controls = mediaControls(controller),
            ),
        )
    }

    private fun mediaControl(args: MediaControlArgsData): ActionResult {
        val action = args.action.lowercase(Locale.US)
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
            MediaControlResultData(
                action = action,
                packageName = controller.packageName,
                app = label,
                playing = playing,
            ),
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

    private fun mediaControls(controller: MediaController): MediaControlsData {
        val actions = controller.playbackState?.actions ?: 0L
        return MediaControlsData(
            play = actions and PlaybackState.ACTION_PLAY != 0L,
            pause = actions and PlaybackState.ACTION_PAUSE != 0L,
            next = actions and PlaybackState.ACTION_SKIP_TO_NEXT != 0L,
            previous = actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS != 0L,
            stop = actions and PlaybackState.ACTION_STOP != 0L,
        )
    }

    // --------------------------------------------------------------------- DND

    private fun setDnd(args: SetDndArgsData): ActionResult {
        val mode = args.mode.lowercase(Locale.US)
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
                DndResultData(requested = mode, actual = current, verified = true),
            )
        }
        return try {
            manager.setInterruptionFilter(filter)
            val actual = dndMode(manager.currentInterruptionFilter)
            ActionResult(
                true,
                "Do Not Disturb is now ${describeDnd(actual)}.",
                DndResultData(requested = mode, actual = actual, verified = actual == mode),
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

    private fun searchContacts(args: SearchContactsArgsData): ActionResult {
        val query = args.query.trim()
        if (query.isEmpty() || query.length > 80) {
            return ActionResult(false, "Contact search needs 1 to 80 characters.")
        }
        val limit = args.limit ?: 5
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
                ContactsResultData(contacts = emptyList()),
            )
        }
        return ActionResult(
            true,
            "Found ${matches.size} contact${if (matches.size == 1) "" else "s"} matching \"$query\".",
            ContactsResultData(contacts = matches.map { contactJson(it) }),
        )
    }

    private fun contactJson(entry: ContactEntry): ContactItemData = ContactItemData(
        name = ContactLookup.displayName(entry),
        phones = entry.phones,
        emails = entry.emails,
    )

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

    private fun callContact(args: CallContactArgsData): ActionResult {
        val resolved = resolveRecipient(
            args.name.trim(),
            args.number.trim(),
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
            CallResultData(name = target.name, number = target.number)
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
    private fun readSms(args: ReadSmsArgsData): ActionResult {
        val contact = args.contact.trim()
        val query = args.query.trim()
        val limit = args.limit ?: 10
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
        val conversations = SmsInbox.conversations(all).map { conversation ->
            SmsConversationData(
                from = conversation.from,
                lastAt = conversation.lastAt,
                time = smsTime(conversation.lastAt),
                count = conversation.count,
            )
        }
        var payload = SmsResultData(
            messages = emptyList(),
            conversations = conversations,
            matched = 0,
            total = 0,
            source = source,
            note = if (inboxAccess) {
                null
            } else {
                "SMS inbox access is not granted. This only includes texts captured from " +
                    "notifications while notification access was on; older inbox history is " +
                    "invisible. Grant READ_SMS with Shizuku or adb to read the inbox."
            },
        )
        if (all.isEmpty()) {
            val summary = if (inboxAccess) {
                "The SMS inbox has no readable texts."
            } else {
                "SMS inbox access is not granted, and no texts have been captured from " +
                    "notifications. Jude cannot read inbox history without SMS access."
            }
            return ActionResult(true, summary, payload)
        }
        val matched = SmsInbox.filter(all, contact, query)
        val messages = matched.take(limit).map { message ->
            SmsMessageData(
                from = message.from,
                text = message.text,
                at = message.at,
                time = smsTime(message.at),
            )
        }
        val label = if (inboxAccess) "inbox texts" else "captured texts"
        val filtered = contact.isNotEmpty() || query.isNotEmpty()
        val limitation = if (inboxAccess) "" else " SMS inbox access is not granted, so older texts are invisible."
        val summary = when {
            matched.isNotEmpty() && matched.size > messages.size ->
                "Showing ${messages.size} of ${matched.size} " +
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
        payload = payload.copy(
            messages = messages,
            matched = matched.size,
            shown = messages.size,
            total = all.size,
        )
        return ActionResult(true, summary, payload)
    }

    private fun smsTime(at: Long): String =
        if (at <= 0L) "" else SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(at))

    private fun composeSms(args: ComposeSmsArgsData): ActionResult {
        val body = args.body.trim()
        if (body.length > 2000) {
            return ActionResult(false, "Message body can be at most 2000 characters.")
        }
        val name = args.name.trim()
        val number = args.number.trim()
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
            ComposedSmsResultData(number = recipient, hasBody = body.isNotEmpty())
        })
    }

    private fun composeEmail(args: ComposeEmailArgsData): ActionResult {
        val to = args.to.trim()
        if (to.isEmpty() || to.length > 254 || !to.contains("@")) {
            return ActionResult(false, "A valid email address is required.")
        }
        val subject = args.subject.trim()
        val body = args.body.trim()
        if (subject.length > 200) return ActionResult(false, "Email subject can be at most 200 characters.")
        if (body.length > 2000) return ActionResult(false, "Email body can be at most 2000 characters.")
        val uri = Uri.parse(
            "mailto:" + Uri.encode(to) +
                "?subject=" + Uri.encode(subject) +
                "&body=" + Uri.encode(body),
        )
        return launch(Intent(Intent.ACTION_SENDTO, uri), "Opened the email composer.", {
            ComposedEmailResultData(
                to = to,
                hasSubject = subject.isNotEmpty(),
                hasBody = body.isNotEmpty(),
            )
        })
    }

    private fun openMaps(args: OpenMapsArgsData): ActionResult {
        val query = args.query.trim()
        if (query.isEmpty() || query.length > 200) {
            return ActionResult(false, "A map search or destination needs 1 to 200 characters.")
        }
        val navigate = args.navigate
        val mode = args.mode.trim().lowercase(Locale.US).ifEmpty { "driving" }
        if (navigate && mode !in mapModes) {
            return ActionResult(false, "Travel mode must be driving, walking, cycling, or transit.")
        }
        if (!navigate) {
            val uri = Uri.parse("geo:0,0?q=" + Uri.encode(query))
            return launch(Intent(Intent.ACTION_VIEW, uri), "Opened maps for \"$query\".", {
                MapsResultData(query = query)
            })
        }
        return launch(navigationIntents(query, mode), "Opened $mode navigation to \"$query\".", {
            MapsResultData(query = query, navigate = true, mode = mode)
        })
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
        val names = candidates.joinToString(", ") { "${it.first} (${it.second})" }
        return ActionResult(
            false,
            "Several contacts match that $verb request: $names. Ask which one the user meant.",
            RecipientsResultData(
                candidates = candidates.map { RecipientCandidateData(it.first, it.second) },
            ),
        )
    }

    // ----------------------------------------------------------------- spotify

    private fun spotifyStatus(): ActionResult {
        var data = SpotifyStatusResultData(
            configured = SpotifyAuth.configured(),
            authenticated = SpotifyAuth.isConnected(context),
            activeDevice = null,
        )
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
            data = data.copy(
                playing = playback.playing,
                track = playback.track,
                artist = playback.artist,
                album = playback.album,
                uri = playback.uri,
                activeDevice = if (playback.deviceName.isNotBlank() || playback.deviceType.isNotBlank()) {
                    SpotifyDeviceData(
                        id = playback.deviceId,
                        name = playback.deviceName,
                        type = playback.deviceType,
                        volumePercent = playback.deviceVolume,
                    )
                } else {
                    null
                },
            )
            ActionResult(true, describePlayback(playback), data)
        } catch (e: SpotifyApi.ApiException) {
            ActionResult(false, e.message ?: "Spotify status failed.", data)
        }
    }

    private fun spotifySearch(args: SpotifySearchArgsData): ActionResult {
        val query = args.query.trim()
        if (query.isEmpty() || query.length > 200) {
            return ActionResult(false, "Spotify search needs 1 to 200 characters.")
        }
        val type = args.type.trim().lowercase(Locale.US).ifEmpty { "track" }
        if (type !in setOf("track", "album", "artist", "playlist")) {
            return ActionResult(false, "Spotify search type must be track, album, artist, or playlist.")
        }
        val limit = args.limit ?: 5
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
            val noun = if (hits.size == 1) type else "${type}s"
            ActionResult(
                true,
                if (hits.isEmpty()) {
                    "No Spotify $noun found for \"$query\"."
                } else {
                    "Found ${hits.size} Spotify $noun for \"$query\"."
                },
                SpotifySearchResultData(
                    configured = true,
                    authenticated = true,
                    query = query,
                    type = type,
                    count = hits.size,
                    results = hits.map { hitJson(it) },
                ),
            )
        } catch (e: SpotifyApi.ApiException) {
            ActionResult(false, e.message ?: "Spotify search failed.")
        }
    }

    private fun spotifyPlay(args: SpotifyPlayArgsData): ActionResult {
        spotifyReady()?.let { return it }
        val query = args.query.trim()
        val requestedUri = args.uri.trim()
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
            val data = playbackData(playback).copy(
                requestedUri = uri,
                requestedType = type,
                verified = verified,
            )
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
                    playbackData(current).copy(action = action, verified = true),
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
            val data = playbackData(after).copy(action = action)
            when (action) {
                "pause" -> when {
                    after == null -> ActionResult(
                        false,
                        "Spotify accepted pause, but no active device reports its state.",
                        data.copy(verified = false),
                    )
                    !after.playing -> ActionResult(
                        true,
                        if (after.track.isBlank()) "Paused Spotify." else "Paused \"${after.track}\".",
                        data.copy(verified = true),
                    )
                    else -> ActionResult(
                        false,
                        "Spotify still reports \"${after.track}\" as playing.",
                        data.copy(verified = false),
                    )
                }
                else -> {
                    val verified = after != null && (before == null || after.uri != before.uri)
                    val verb = if (action == "next") "Skipped" else "Went back"
                    when {
                        after == null -> ActionResult(
                            false,
                            "Spotify accepted the $action command, but no active device reports its state.",
                            data.copy(verified = false),
                        )
                        verified -> ActionResult(
                            true,
                            if (after.track.isBlank()) {
                                "Spotify $verb."
                            } else {
                                "$verb to \"${after.track}\"${byArtist(after)}."
                            },
                            data.copy(verified = true),
                        )
                        else -> ActionResult(
                            false,
                            "Spotify accepted the $action command, but still reports \"${after.track}\".",
                            data.copy(verified = false),
                        )
                    }
                }
            }
        } catch (e: SpotifyApi.ApiException) {
            ActionResult(false, e.message ?: "Spotify control failed.")
        }
    }

    private fun spotifyOpen(args: SpotifyOpenArgsData): ActionResult {
        val query = args.query.trim()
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
            SpotifyOpenResultData(opened = true, packageName = SPOTIFY_PACKAGE),
        )
    }

    private fun openSpotifySearch(query: String, note: String): ActionResult {
        val uri = Uri.parse("spotify:search:" + Uri.encode(query))
        val intent = Intent(Intent.ACTION_VIEW, uri).setPackage(SPOTIFY_PACKAGE)
        val message = "Opened Spotify search for \"$query\"." + if (note.isBlank()) "" else " $note"
        return startSpotifyIntent(
            intent,
            message,
            SpotifySearchResultData(
                configured = SpotifyAuth.configured(),
                authenticated = SpotifyAuth.isConnected(context),
                query = query,
                opened = true,
            ),
        )
    }

    private fun startSpotifyIntent(
        intent: Intent,
        successMessage: String,
        payload: ToolResult,
    ): ActionResult {
        if (!AppVisibility.visible) {
            return ActionResult(
                false,
                "That needs Jude open on screen. Android blocks background app launches.",
            )
        }
        return try {
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            ActionResult(true, successMessage, payload)
        } catch (e: ActivityNotFoundException) {
            ActionResult(false, "Spotify is not installed on this phone.", payload.opened(false))
        } catch (e: SecurityException) {
            ActionResult(false, "Android blocked opening Spotify: ${e.message}")
        } catch (e: Exception) {
            ActionResult(false, "Could not open Spotify: ${e.message}")
        }
    }

    private fun ToolResult.opened(value: Boolean): ToolResult = when (this) {
        is SpotifyOpenResultData -> copy(opened = value)
        is SpotifySearchResultData -> copy(opened = value)
        else -> this
    }

    private fun playbackData(playback: SpotifyApi.Playback?): SpotifyPlaybackResultData =
        SpotifyPlaybackResultData(
            playing = playback?.playing ?: false,
            track = playback?.track.orEmpty(),
            artist = playback?.artist.orEmpty(),
            album = playback?.album.orEmpty(),
            uri = playback?.uri.orEmpty(),
            activeDevice = if (
                playback != null &&
                (playback.deviceName.isNotBlank() || playback.deviceType.isNotBlank())
            ) {
                SpotifyDeviceData(
                    id = playback.deviceId,
                    name = playback.deviceName,
                    type = playback.deviceType,
                    volumePercent = playback.deviceVolume,
                )
            } else {
                null
            },
        )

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

    private fun hitJson(hit: SpotifyApi.Hit): SpotifyHitData = SpotifyHitData(
        type = hit.type,
        name = hit.name,
        artist = hit.artist,
        album = hit.album,
        uri = hit.uri,
        id = hit.id,
    )

    // ------------------------------------------------------------------ status


    private fun deviceStatus(): ActionResult {
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val timezone = TimeZone.getDefault().id

        var batteryPercent: Int? = null
        var chargingNow: Boolean? = null
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        if (battery != null) {
            val level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            batteryPercent = if (level >= 0 && scale > 0) (level * 100f / scale).roundToInt() else -1
            val status = battery.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            chargingNow = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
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
            NetworkData(
                transport = transport,
                validated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) ?: false,
            )
        }

        var volumes: VolumeLevelsData? = null
        var ringerMode: String? = null
        val audio = context.getSystemService(AudioManager::class.java)
        if (audio != null) {
            val levels = listOf(
                "media" to AudioManager.STREAM_MUSIC,
                "ring" to AudioManager.STREAM_RING,
                "alarm" to AudioManager.STREAM_ALARM,
                "notification" to AudioManager.STREAM_NOTIFICATION,
            ).associate { (name, stream) ->
                val max = audio.getStreamMaxVolume(stream)
                val current = audio.getStreamVolume(stream)
                name to if (max > 0) (current * 100f / max).roundToInt() else 0
            }
            volumes = VolumeLevelsData(
                media = levels.getValue("media"),
                ring = levels.getValue("ring"),
                alarm = levels.getValue("alarm"),
                notification = levels.getValue("notification"),
            )
            ringerMode = when (audio.ringerMode) {
                AudioManager.RINGER_MODE_SILENT -> "silent"
                AudioManager.RINGER_MODE_VIBRATE -> "vibrate"
                else -> "normal"
            }
        }

        val notifications = context.getSystemService(NotificationManager::class.java)
        var dndAccess: Boolean? = null
        var dnd: String? = null
        if (notifications != null) {
            val access = notifications.isNotificationPolicyAccessGranted
            dndAccess = access
            if (access) {
                dnd = dndMode(notifications.currentInterruptionFilter)
            }
        }

        val power = context.getSystemService(PowerManager::class.java)
        val data = DeviceStatusResultData(
            time = time,
            timezone = timezone,
            batteryPercent = batteryPercent,
            charging = chargingNow,
            network = network,
            volumes = volumes,
            ringerMode = ringerMode,
            dndAccess = dndAccess,
            dnd = dnd,
            notificationAccess = CapabilityState.notificationAccess(context),
            contactsAccess = CapabilityState.contactsGranted(context),
            callAccess = CapabilityState.callGranted(context),
            screenOn = power?.isInteractive ?: true,
            device = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
            androidVersion = Build.VERSION.RELEASE,
            sdkInt = Build.VERSION.SDK_INT,
            appVersion = BuildConfig.VERSION_NAME,
            appVersionCode = BuildConfig.VERSION_CODE,
            locale = Locale.getDefault().toLanguageTag(),
            actionsEnabled = ActionSettings.actionsEnabled(context),
            backgroundBridge = ActionSettings.backgroundEnabled(context),
            reminders = reminders.all().size,
        )

        val batteryText = batteryPercent
            ?.let { if (it >= 0) "$it% battery" else "battery unknown" }
            ?: "battery unknown"
        val charging = if (chargingNow == true) " (charging)" else ""
        val transport = network?.transport ?: "offline"
        val media = volumes?.media ?: -1
        return ActionResult(
            true,
            "It is $time, $batteryText$charging, $transport, media volume $media%.",
            data,
        )
    }

    companion object {
        private const val SPOTIFY_PACKAGE = "com.spotify.music"
        private const val GOOGLE_MAPS_PACKAGE = "com.google.android.apps.maps"
        private val mapModes = setOf("driving", "walking", "cycling", "transit")
    }
}

// One-time codes are never surfaced verbatim when the notification says it is a code.
private val otpHint = Regex("(?i)\\b(otp|one[- ]time|verification|verify|code|kód|kódot|jelszó)\\b")
private val otpCode = Regex("\\b\\d{4,8}\\b")
