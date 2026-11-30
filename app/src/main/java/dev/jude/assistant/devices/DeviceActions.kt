package dev.jude.assistant.devices

import android.content.Context
import dev.jude.assistant.BuildConfig
import dev.jude.assistant.actions.ActionFailure
import dev.jude.assistant.actions.ActionResult
import dev.jude.assistant.actions.ActionSettings
import dev.jude.assistant.actions.AppActions
import dev.jude.assistant.actions.ConfirmationActions
import dev.jude.assistant.actions.ContactActions
import dev.jude.assistant.actions.LocationActions
import dev.jude.assistant.actions.MediaActions
import dev.jude.assistant.actions.NotificationActions
import dev.jude.assistant.actions.PhoneAction
import dev.jude.assistant.actions.SpotifyActions
import dev.jude.assistant.actions.SystemActions
import dev.jude.assistant.actions.ToolPayloads
import dev.jude.assistant.automation.AutomationTools
import dev.jude.assistant.calendar.CalendarActions
import dev.jude.assistant.capture.CaptureActions
import dev.jude.assistant.reminders.ReminderTools
import dev.jude.contracts.AutomationCreateArgs
import dev.jude.contracts.AutomationDeleteArgs
import dev.jude.contracts.AutomationListArgs
import dev.jude.contracts.AutomationPauseArgs
import dev.jude.contracts.AutomationUpdateArgs
import dev.jude.contracts.CalendarEventsArgs
import dev.jude.contracts.CallContactArgs
import dev.jude.contracts.CancelReminderArgs
import dev.jude.contracts.ComposeEmailArgs
import dev.jude.contracts.ComposeSmsArgs
import dev.jude.contracts.ControlTorchArgs
import dev.jude.contracts.CreateEventArgs
import dev.jude.contracts.DeleteEventArgs
import dev.jude.contracts.DismissNotificationArgs
import dev.jude.contracts.ListNotificationsArgs
import dev.jude.contracts.LocationArgs
import dev.jude.contracts.MediaControlArgs
import dev.jude.contracts.OpenAppArgs
import dev.jude.contracts.OpenMapsArgs
import dev.jude.contracts.OpenUrlArgs
import dev.jude.contracts.ReadSmsArgs
import dev.jude.contracts.ReminderAddArgs
import dev.jude.contracts.ReminderDoneArgs
import dev.jude.contracts.ReminderListArgs
import dev.jude.contracts.ReminderUpdateArgs
import dev.jude.contracts.ReplyNotificationArgs
import dev.jude.contracts.SearchContactsArgs
import dev.jude.contracts.SetAlarmArgs
import dev.jude.contracts.SetDndArgs
import dev.jude.contracts.SetTimerArgs
import dev.jude.contracts.SetVolumeArgs
import dev.jude.contracts.SpotifyOpenArgs
import dev.jude.contracts.SpotifyPlayArgs
import dev.jude.contracts.SpotifySearchArgs
import dev.jude.contracts.UndoEventDeleteArgs
import dev.jude.contracts.UpdateEventArgs
import kotlinx.serialization.json.JsonObject



/**
 * Composition root for the `phone_*` MCP tools: resolves the [PhoneAction], applies the user's
 * settings, and delegates to the capability that owns the work. Each capability lives in its own
 * file and needs only a [Context].
 */
class DeviceActions(context: Context) {

    private val context = context.applicationContext
    private val reminders = ReminderTools(this.context)
    private val automations = AutomationTools(this.context)
    private val system = SystemActions(this.context)
    private val media = MediaActions(this.context)
    private val notifications = NotificationActions(this.context)
    private val spotify = SpotifyActions(this.context)
    private val contacts = ContactActions(this.context)
    private val apps = AppActions(this.context)
    private val capture = CaptureActions(this.context)
    private val location = LocationActions(this.context)
    private val calendar = CalendarActions(this.context)
    private val confirmation = ConfirmationActions(this.context)

    fun execute(tool: String, args: JsonObject): ActionResult =
        ActionFailure.wrap(tool, BuildConfig.DEBUG) { executeUnchecked(tool, args) }

    private fun executeUnchecked(tool: String, args: JsonObject): ActionResult {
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
            PhoneAction.SET_TIMER -> reminders.setTimer(typed as? SetTimerArgs ?: SetTimerArgs())
            PhoneAction.SET_ALARM -> reminders.setAlarm(typed as? SetAlarmArgs ?: SetAlarmArgs())
            PhoneAction.REMINDER_ADD ->
                reminders.addReminder(typed as? ReminderAddArgs ?: ReminderAddArgs())
            PhoneAction.REMINDER_LIST ->
                reminders.listTasks(typed as? ReminderListArgs ?: ReminderListArgs())
            PhoneAction.REMINDER_UPDATE ->
                reminders.updateReminder(typed as? ReminderUpdateArgs ?: ReminderUpdateArgs())
            PhoneAction.REMINDER_DONE ->
                reminders.doneReminder(typed as? ReminderDoneArgs ?: ReminderDoneArgs())
            PhoneAction.AUTOMATION_CREATE ->
                automations.create(typed as? AutomationCreateArgs ?: AutomationCreateArgs())
            PhoneAction.AUTOMATION_LIST ->
                automations.list(typed as? AutomationListArgs ?: AutomationListArgs())
            PhoneAction.AUTOMATION_UPDATE ->
                automations.update(typed as? AutomationUpdateArgs ?: AutomationUpdateArgs())
            PhoneAction.AUTOMATION_PAUSE ->
                automations.pause(typed as? AutomationPauseArgs ?: AutomationPauseArgs())
            PhoneAction.AUTOMATION_DELETE ->
                automations.delete(typed as? AutomationDeleteArgs ?: AutomationDeleteArgs())
            PhoneAction.CONTROL_TORCH -> system.controlTorch(typed as? ControlTorchArgs ?: ControlTorchArgs())
            PhoneAction.SET_VOLUME -> system.setVolume(typed as? SetVolumeArgs ?: SetVolumeArgs())
            PhoneAction.OPEN_APP -> apps.openApp(typed as? OpenAppArgs ?: OpenAppArgs())
            PhoneAction.OPEN_URL -> apps.openUrl(typed as? OpenUrlArgs ?: OpenUrlArgs())
            PhoneAction.TAKE_PHOTO -> capture.takePhoto()
            PhoneAction.SCREENSHOT -> capture.screenshot()
            PhoneAction.DEVICE_STATUS -> system.deviceStatus()
            PhoneAction.LOCATION ->
                location.location(typed as? LocationArgs ?: LocationArgs())
            PhoneAction.LIST_REMINDERS -> reminders.listReminders()
            PhoneAction.CANCEL_REMINDER ->
                reminders.cancelReminder(typed as? CancelReminderArgs ?: CancelReminderArgs())
            PhoneAction.LIST_NOTIFICATIONS ->
                notifications.listNotifications(typed as? ListNotificationsArgs ?: ListNotificationsArgs())
            PhoneAction.READ_SMS -> notifications.readSms(typed as? ReadSmsArgs ?: ReadSmsArgs())
            PhoneAction.CALENDAR_EVENTS ->
                calendar.calendarEvents(typed as? CalendarEventsArgs ?: CalendarEventsArgs())
            PhoneAction.CREATE_EVENT ->
                calendar.createEvent(typed as? CreateEventArgs ?: CreateEventArgs())
            PhoneAction.UPDATE_EVENT ->
                calendar.updateEvent(typed as? UpdateEventArgs ?: UpdateEventArgs())
            PhoneAction.DELETE_EVENT ->
                calendar.deleteEvent(typed as? DeleteEventArgs ?: DeleteEventArgs())
            PhoneAction.UNDO_EVENT_DELETE ->
                calendar.undoDelete(typed as? UndoEventDeleteArgs ?: UndoEventDeleteArgs())
            PhoneAction.DISMISS_NOTIFICATION ->
                notifications.dismissNotification(typed as? DismissNotificationArgs ?: DismissNotificationArgs())
            PhoneAction.REPLY_NOTIFICATION ->
                notifications.replyNotification(typed as? ReplyNotificationArgs ?: ReplyNotificationArgs())
            PhoneAction.MEDIA_STATUS -> media.mediaStatus()
            PhoneAction.MEDIA_CONTROL ->
                media.mediaControl(typed as? MediaControlArgs ?: MediaControlArgs())
            PhoneAction.SET_DND -> system.setDnd(typed as? SetDndArgs ?: SetDndArgs())
            PhoneAction.SEARCH_CONTACTS ->
                contacts.searchContacts(typed as? SearchContactsArgs ?: SearchContactsArgs())
            PhoneAction.CALL_CONTACT ->
                contacts.callContact(typed as? CallContactArgs ?: CallContactArgs())
            PhoneAction.COMPOSE_SMS ->
                contacts.composeSms(typed as? ComposeSmsArgs ?: ComposeSmsArgs())
            PhoneAction.COMPOSE_EMAIL ->
                apps.composeEmail(typed as? ComposeEmailArgs ?: ComposeEmailArgs())
            PhoneAction.OPEN_MAPS -> apps.openMaps(typed as? OpenMapsArgs ?: OpenMapsArgs())
            PhoneAction.SPOTIFY_STATUS -> spotify.spotifyStatus()
            PhoneAction.SPOTIFY_SEARCH ->
                spotify.spotifySearch(typed as? SpotifySearchArgs ?: SpotifySearchArgs())
            PhoneAction.SPOTIFY_PLAY ->
                spotify.spotifyPlay(typed as? SpotifyPlayArgs ?: SpotifyPlayArgs())
            PhoneAction.SPOTIFY_PAUSE -> spotify.spotifyTransport("pause")
            PhoneAction.SPOTIFY_NEXT -> spotify.spotifyTransport("next")
            PhoneAction.SPOTIFY_PREVIOUS -> spotify.spotifyTransport("previous")
            PhoneAction.SPOTIFY_OPEN ->
                spotify.spotifyOpen(typed as? SpotifyOpenArgs ?: SpotifyOpenArgs())
            PhoneAction.REQUEST_CONFIRMATION ->
                ActionResult(false, "Confirmation prompts must go through the bridge.")
        }
    }

    /**
     * Show the Allow / Cancel sheet and wait for the user. The MCP result is always
     * `{ allowed }`; a timeout or an unavailable screen reports `allowed:false`.
     */
    fun requestConfirmation(args: JsonObject, done: (ActionResult) -> Unit) {
        ActionFailure.guard(
            tool = "request_confirmation",
            debug = BuildConfig.DEBUG,
            onFailure = { failure -> done(confirmation.failure(failure.message)) },
        ) {
            confirmation.request(args, done)
        }

    }
}
