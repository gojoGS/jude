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
import dev.jude.contracts.ToolArgs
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
        return dispatch(action, typed)
    }

    private fun dispatch(action: PhoneAction, typed: ToolArgs?): ActionResult =
        when (dispatchGroups.getValue(action)) {
            DispatchGroup.REMINDER -> reminderAction(action, typed)
            DispatchGroup.AUTOMATION -> automationAction(action, typed)
            DispatchGroup.SYSTEM -> systemAction(action, typed)
            DispatchGroup.APP -> appAction(action, typed)
            DispatchGroup.CAPTURE -> captureAction(action)
            DispatchGroup.LOCATION -> location.location(typed as? LocationArgs ?: LocationArgs())
            DispatchGroup.NOTIFICATION -> notificationAction(action, typed)
            DispatchGroup.CALENDAR -> calendarAction(action, typed)
            DispatchGroup.MEDIA -> mediaAction(action, typed)
            DispatchGroup.CONTACT -> contactAction(action, typed)
            DispatchGroup.CONFIRMATION ->
                ActionResult(false, "Confirmation prompts must go through the bridge.")
        }

    private fun reminderAction(action: PhoneAction, typed: ToolArgs?): ActionResult = when (action) {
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
        PhoneAction.LIST_REMINDERS -> reminders.listReminders()
        else -> reminders.cancelReminder(typed as? CancelReminderArgs ?: CancelReminderArgs())
    }

    private fun automationAction(action: PhoneAction, typed: ToolArgs?): ActionResult = when (action) {
        PhoneAction.AUTOMATION_CREATE ->
            automations.create(typed as? AutomationCreateArgs ?: AutomationCreateArgs())
        PhoneAction.AUTOMATION_LIST ->
            automations.list(typed as? AutomationListArgs ?: AutomationListArgs())
        PhoneAction.AUTOMATION_UPDATE ->
            automations.update(typed as? AutomationUpdateArgs ?: AutomationUpdateArgs())
        PhoneAction.AUTOMATION_PAUSE ->
            automations.pause(typed as? AutomationPauseArgs ?: AutomationPauseArgs())
        else -> automations.delete(typed as? AutomationDeleteArgs ?: AutomationDeleteArgs())
    }

    private fun systemAction(action: PhoneAction, typed: ToolArgs?): ActionResult = when (action) {
        PhoneAction.CONTROL_TORCH ->
            system.controlTorch(typed as? ControlTorchArgs ?: ControlTorchArgs())
        PhoneAction.SET_VOLUME -> system.setVolume(typed as? SetVolumeArgs ?: SetVolumeArgs())
        PhoneAction.SET_DND -> system.setDnd(typed as? SetDndArgs ?: SetDndArgs())
        else -> system.deviceStatus()
    }

    private fun appAction(action: PhoneAction, typed: ToolArgs?): ActionResult = when (action) {
        PhoneAction.OPEN_APP -> apps.openApp(typed as? OpenAppArgs ?: OpenAppArgs())
        PhoneAction.OPEN_URL -> apps.openUrl(typed as? OpenUrlArgs ?: OpenUrlArgs())
        PhoneAction.OPEN_MAPS -> apps.openMaps(typed as? OpenMapsArgs ?: OpenMapsArgs())
        else -> apps.composeEmail(typed as? ComposeEmailArgs ?: ComposeEmailArgs())
    }

    private fun captureAction(action: PhoneAction): ActionResult =
        if (action == PhoneAction.TAKE_PHOTO) capture.takePhoto() else capture.screenshot()

    private fun notificationAction(action: PhoneAction, typed: ToolArgs?): ActionResult = when (action) {
        PhoneAction.LIST_NOTIFICATIONS ->
            notifications.listNotifications(typed as? ListNotificationsArgs ?: ListNotificationsArgs())
        PhoneAction.READ_SMS -> notifications.readSms(typed as? ReadSmsArgs ?: ReadSmsArgs())
        PhoneAction.DISMISS_NOTIFICATION ->
            notifications.dismissNotification(typed as? DismissNotificationArgs ?: DismissNotificationArgs())
        else ->
            notifications.replyNotification(typed as? ReplyNotificationArgs ?: ReplyNotificationArgs())
    }

    private fun calendarAction(action: PhoneAction, typed: ToolArgs?): ActionResult = when (action) {
        PhoneAction.CALENDAR_EVENTS ->
            calendar.calendarEvents(typed as? CalendarEventsArgs ?: CalendarEventsArgs())
        PhoneAction.CREATE_EVENT ->
            calendar.createEvent(typed as? CreateEventArgs ?: CreateEventArgs())
        PhoneAction.UPDATE_EVENT ->
            calendar.updateEvent(typed as? UpdateEventArgs ?: UpdateEventArgs())
        PhoneAction.DELETE_EVENT ->
            calendar.deleteEvent(typed as? DeleteEventArgs ?: DeleteEventArgs())
        else -> calendar.undoDelete(typed as? UndoEventDeleteArgs ?: UndoEventDeleteArgs())
    }

    private fun mediaAction(action: PhoneAction, typed: ToolArgs?): ActionResult = when (action) {
        PhoneAction.MEDIA_STATUS -> media.mediaStatus()
        PhoneAction.MEDIA_CONTROL ->
            media.mediaControl(typed as? MediaControlArgs ?: MediaControlArgs())
        PhoneAction.SPOTIFY_STATUS -> spotify.spotifyStatus()
        PhoneAction.SPOTIFY_SEARCH ->
            spotify.spotifySearch(typed as? SpotifySearchArgs ?: SpotifySearchArgs())
        PhoneAction.SPOTIFY_PLAY ->
            spotify.spotifyPlay(typed as? SpotifyPlayArgs ?: SpotifyPlayArgs())
        PhoneAction.SPOTIFY_PAUSE -> spotify.spotifyTransport("pause")
        PhoneAction.SPOTIFY_NEXT -> spotify.spotifyTransport("next")
        PhoneAction.SPOTIFY_PREVIOUS -> spotify.spotifyTransport("previous")
        else -> spotify.spotifyOpen(typed as? SpotifyOpenArgs ?: SpotifyOpenArgs())
    }

    private fun contactAction(action: PhoneAction, typed: ToolArgs?): ActionResult = when (action) {
        PhoneAction.SEARCH_CONTACTS ->
            contacts.searchContacts(typed as? SearchContactsArgs ?: SearchContactsArgs())
        PhoneAction.CALL_CONTACT ->
            contacts.callContact(typed as? CallContactArgs ?: CallContactArgs())
        else -> contacts.composeSms(typed as? ComposeSmsArgs ?: ComposeSmsArgs())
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

    /** The handler family each action belongs to. */
    internal enum class DispatchGroup {
        REMINDER,
        AUTOMATION,
        SYSTEM,
        APP,
        CAPTURE,
        LOCATION,
        NOTIFICATION,
        CALENDAR,
        MEDIA,
        CONTACT,
        CONFIRMATION,
    }

    companion object {
        /**
         * Every action's group. Built with `put` rather than `associateBy` so a duplicate entry
         * cannot disappear silently, and pinned to [PhoneAction.entries] by a unit test: an action
         * that is missing here fails loudly instead of falling into another group's catch-all.
         */
        internal val dispatchGroups: Map<PhoneAction, DispatchGroup> = buildMap {
            fun group(tag: DispatchGroup, vararg actions: PhoneAction) = actions.forEach {
                require(put(it, tag) == null) { "Duplicate dispatch group for $it" }
            }
            group(
                DispatchGroup.REMINDER,
                PhoneAction.SET_TIMER,
                PhoneAction.SET_ALARM,
                PhoneAction.REMINDER_ADD,
                PhoneAction.REMINDER_LIST,
                PhoneAction.REMINDER_UPDATE,
                PhoneAction.REMINDER_DONE,
                PhoneAction.LIST_REMINDERS,
                PhoneAction.CANCEL_REMINDER,
            )
            group(
                DispatchGroup.AUTOMATION,
                PhoneAction.AUTOMATION_CREATE,
                PhoneAction.AUTOMATION_LIST,
                PhoneAction.AUTOMATION_UPDATE,
                PhoneAction.AUTOMATION_PAUSE,
                PhoneAction.AUTOMATION_DELETE,
            )
            group(
                DispatchGroup.SYSTEM,
                PhoneAction.CONTROL_TORCH,
                PhoneAction.SET_VOLUME,
                PhoneAction.DEVICE_STATUS,
                PhoneAction.SET_DND,
            )
            group(
                DispatchGroup.APP,
                PhoneAction.OPEN_APP,
                PhoneAction.OPEN_URL,
                PhoneAction.OPEN_MAPS,
                PhoneAction.COMPOSE_EMAIL,
            )
            group(DispatchGroup.CAPTURE, PhoneAction.TAKE_PHOTO, PhoneAction.SCREENSHOT)
            group(DispatchGroup.LOCATION, PhoneAction.LOCATION)
            group(
                DispatchGroup.NOTIFICATION,
                PhoneAction.LIST_NOTIFICATIONS,
                PhoneAction.READ_SMS,
                PhoneAction.DISMISS_NOTIFICATION,
                PhoneAction.REPLY_NOTIFICATION,
            )
            group(
                DispatchGroup.CALENDAR,
                PhoneAction.CALENDAR_EVENTS,
                PhoneAction.CREATE_EVENT,
                PhoneAction.UPDATE_EVENT,
                PhoneAction.DELETE_EVENT,
                PhoneAction.UNDO_EVENT_DELETE,
            )
            group(
                DispatchGroup.MEDIA,
                PhoneAction.MEDIA_STATUS,
                PhoneAction.MEDIA_CONTROL,
                PhoneAction.SPOTIFY_STATUS,
                PhoneAction.SPOTIFY_SEARCH,
                PhoneAction.SPOTIFY_PLAY,
                PhoneAction.SPOTIFY_PAUSE,
                PhoneAction.SPOTIFY_NEXT,
                PhoneAction.SPOTIFY_PREVIOUS,
                PhoneAction.SPOTIFY_OPEN,
            )
            group(
                DispatchGroup.CONTACT,
                PhoneAction.SEARCH_CONTACTS,
                PhoneAction.CALL_CONTACT,
                PhoneAction.COMPOSE_SMS,
            )
            group(DispatchGroup.CONFIRMATION, PhoneAction.REQUEST_CONFIRMATION)
        }
    }
}
