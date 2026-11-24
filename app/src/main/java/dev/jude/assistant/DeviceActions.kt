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
    private val apps = AppActions(this.context)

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
            PhoneAction.OPEN_APP -> apps.openApp(typed as? OpenAppArgsData ?: OpenAppArgsData())
            PhoneAction.OPEN_URL -> apps.openUrl(typed as? OpenUrlArgsData ?: OpenUrlArgsData())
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
            PhoneAction.COMPOSE_EMAIL ->
                apps.composeEmail(typed as? ComposeEmailArgsData ?: ComposeEmailArgsData())
            PhoneAction.OPEN_MAPS -> apps.openMaps(typed as? OpenMapsArgsData ?: OpenMapsArgsData())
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

}
