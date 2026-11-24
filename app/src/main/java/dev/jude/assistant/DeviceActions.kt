package dev.jude.assistant

import android.app.Notification
import android.app.NotificationManager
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
    private val reminders = ReminderActions(this.context)
    private val system = SystemActions(this.context)
    private val media = MediaActions(this.context)
    private val notifications = NotificationActions(this.context)
    private val spotify = SpotifyActions(this.context)
    private val contacts = ContactActions(this.context)

    private data class AppEntry(val label: String, val packageName: String, val activityName: String)

    fun execute(tool: String, args: JSONObject): ActionResult =
        ActionFailure.wrap(tool, BuildConfig.DEBUG) { executeUnchecked(tool, args) }

    private fun executeUnchecked(tool: String, args: JSONObject): ActionResult {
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
            PhoneAction.SET_TIMER -> reminders.setTimer(typed as? TimerArgsData ?: TimerArgsData())
            PhoneAction.SET_ALARM -> reminders.setAlarm(typed as? AlarmArgsData ?: AlarmArgsData())
            PhoneAction.CONTROL_TORCH -> system.controlTorch(typed as? TorchArgsData ?: TorchArgsData())
            PhoneAction.SET_VOLUME -> system.setVolume(typed as? VolumeArgsData ?: VolumeArgsData())
            PhoneAction.OPEN_APP -> openApp(typed as? OpenAppArgsData ?: OpenAppArgsData())
            PhoneAction.OPEN_URL -> openUrl(typed as? OpenUrlArgsData ?: OpenUrlArgsData())
            PhoneAction.DEVICE_STATUS -> system.deviceStatus()
            PhoneAction.LIST_REMINDERS -> reminders.listReminders()
            PhoneAction.CANCEL_REMINDER ->
                reminders.cancelReminder(typed as? CancelReminderArgsData ?: CancelReminderArgsData())
            PhoneAction.LIST_NOTIFICATIONS ->
                notifications.listNotifications(typed as? ListNotificationsArgsData ?: ListNotificationsArgsData())
            PhoneAction.READ_SMS -> notifications.readSms(typed as? ReadSmsArgsData ?: ReadSmsArgsData())
            PhoneAction.DISMISS_NOTIFICATION ->
                notifications.dismissNotification(typed as? DismissNotificationArgsData ?: DismissNotificationArgsData())
            PhoneAction.MEDIA_STATUS -> media.mediaStatus()
            PhoneAction.MEDIA_CONTROL ->
                media.mediaControl(typed as? MediaControlArgsData ?: MediaControlArgsData())
            PhoneAction.SET_DND -> system.setDnd(typed as? SetDndArgsData ?: SetDndArgsData())
            PhoneAction.SEARCH_CONTACTS ->
                contacts.searchContacts(typed as? SearchContactsArgsData ?: SearchContactsArgsData())
            PhoneAction.CALL_CONTACT ->
                contacts.callContact(typed as? CallContactArgsData ?: CallContactArgsData())
            PhoneAction.COMPOSE_SMS ->
                contacts.composeSms(typed as? ComposeSmsArgsData ?: ComposeSmsArgsData())
            PhoneAction.COMPOSE_EMAIL -> composeEmail(typed as? ComposeEmailArgsData ?: ComposeEmailArgsData())
            PhoneAction.OPEN_MAPS -> openMaps(typed as? OpenMapsArgsData ?: OpenMapsArgsData())
            PhoneAction.SPOTIFY_STATUS -> spotify.spotifyStatus()
            PhoneAction.SPOTIFY_SEARCH ->
                spotify.spotifySearch(typed as? SpotifySearchArgsData ?: SpotifySearchArgsData())
            PhoneAction.SPOTIFY_PLAY ->
                spotify.spotifyPlay(typed as? SpotifyPlayArgsData ?: SpotifyPlayArgsData())
            PhoneAction.SPOTIFY_PAUSE -> spotify.spotifyTransport("pause")
            PhoneAction.SPOTIFY_NEXT -> spotify.spotifyTransport("next")
            PhoneAction.SPOTIFY_PREVIOUS -> spotify.spotifyTransport("previous")
            PhoneAction.SPOTIFY_OPEN ->
                spotify.spotifyOpen(typed as? SpotifyOpenArgsData ?: SpotifyOpenArgsData())
            PhoneAction.REQUEST_CONFIRMATION ->
                ActionResult(false, "Confirmation prompts must go through the bridge.")
        }
    }

    /**
     * Show the Allow / Cancel sheet and wait for the user. The MCP result is always
     * `{ allowed }`; a timeout or an unavailable screen reports `allowed:false`.
     */
    fun requestConfirmation(args: JSONObject, done: (ActionResult) -> Unit) {
        ActionFailure.guard(
            tool = "request_confirmation",
            debug = BuildConfig.DEBUG,
            onFailure = { failure -> done(confirmationResult(false, failure.message)) },
        ) {
            requestConfirmationUnchecked(args, done)
        }
    }

    private fun requestConfirmationUnchecked(args: JSONObject, done: (ActionResult) -> Unit) {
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
        if (title.length < ActionLimits.TITLE_MIN || title.length > ActionLimits.TITLE_MAX) {
            return done(
                confirmationResult(
                    false,
                    "Confirmation title must be ${ActionLimits.TITLE_MIN} to ${ActionLimits.TITLE_MAX} characters.",
                ),
            )
        }
        if (kind.length > ActionLimits.KIND_MAX) {
            return done(confirmationResult(false, "Confirmation kind can be at most ${ActionLimits.KIND_MAX} characters."))
        }
        if (message.length > ActionLimits.MESSAGE_MAX) {
            return done(confirmationResult(false, "Confirmation message can be at most ${ActionLimits.MESSAGE_MAX} characters."))
        }
        if (note.length > ActionLimits.NOTE_MAX) {
            return done(confirmationResult(false, "Confirmation note can be at most ${ActionLimits.NOTE_MAX} characters."))
        }
        if (allowLabel.length > ActionLimits.ALLOW_LABEL_MAX) {
            return done(
                confirmationResult(
                    false,
                    "Confirmation button label can be at most ${ActionLimits.ALLOW_LABEL_MAX} characters.",
                ),
            )
        }
        val fields = ArrayList<DetailFact>()
        if (confirmation.fields.size > ActionLimits.FIELDS_MAX) {
            return done(confirmationResult(false, "A confirmation can show at most ${ActionLimits.FIELDS_MAX} fields."))
        }
        for (field in confirmation.fields) {
            val label = field.label.trim()
            val value = field.value.trim()
            if (
                label.length < ActionLimits.FIELD_LABEL_MIN ||
                label.length > ActionLimits.FIELD_LABEL_MAX ||
                value.length < ActionLimits.FIELD_VALUE_MIN ||
                value.length > ActionLimits.FIELD_VALUE_MAX
            ) {
                return done(
                    confirmationResult(
                        false,
                        "A confirmation field needs a label of ${ActionLimits.FIELD_LABEL_MIN} to " +
                            "${ActionLimits.FIELD_LABEL_MAX} and a value of ${ActionLimits.FIELD_VALUE_MIN} to " +
                            "${ActionLimits.FIELD_VALUE_MAX} characters.",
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
        return ActionLaunch.open(context, listOf(intent), "Opening ${app.label}.", {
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
        return ActionLaunch.open(context, listOf(Intent(Intent.ACTION_VIEW, uri)), "Opening the link.", {
            LinkResultData(url = raw)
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
        return ActionLaunch.open(context, listOf(Intent(Intent.ACTION_SENDTO, uri)), "Opened the email composer.", {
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
            return ActionLaunch.open(context, listOf(Intent(Intent.ACTION_VIEW, uri)), "Opened maps for \"$query\".", {
                MapsResultData(query = query)
            })
        }
        return ActionLaunch.open(context, navigationIntents(query, mode), "Opened $mode navigation to \"$query\".", {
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

    companion object {
        private const val GOOGLE_MAPS_PACKAGE = "com.google.android.apps.maps"
        private val mapModes = setOf("driving", "walking", "cycling", "transit")
    }
}
