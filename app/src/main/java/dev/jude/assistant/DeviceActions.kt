package dev.jude.assistant

import android.content.Context

import org.json.JSONObject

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
            PhoneAction.REMINDER_ADD ->
                reminders.addReminder(typed as? ReminderAddArgsData ?: ReminderAddArgsData())
            PhoneAction.REMINDER_LIST ->
                reminders.listTasks(typed as? ReminderListArgsData ?: ReminderListArgsData())
            PhoneAction.REMINDER_UPDATE ->
                reminders.updateReminder(typed as? ReminderUpdateArgsData ?: ReminderUpdateArgsData())
            PhoneAction.REMINDER_DONE ->
                reminders.doneReminder(typed as? ReminderDoneArgsData ?: ReminderDoneArgsData())
            PhoneAction.AUTOMATION_CREATE ->
                automations.create(typed as? AutomationCreateArgsData ?: AutomationCreateArgsData())
            PhoneAction.AUTOMATION_LIST ->
                automations.list(typed as? AutomationListArgsData ?: AutomationListArgsData())
            PhoneAction.AUTOMATION_UPDATE ->
                automations.update(typed as? AutomationUpdateArgsData ?: AutomationUpdateArgsData())
            PhoneAction.AUTOMATION_PAUSE ->
                automations.pause(typed as? AutomationPauseArgsData ?: AutomationPauseArgsData())
            PhoneAction.AUTOMATION_DELETE ->
                automations.delete(typed as? AutomationDeleteArgsData ?: AutomationDeleteArgsData())
            PhoneAction.CONTROL_TORCH -> system.controlTorch(typed as? TorchArgsData ?: TorchArgsData())
            PhoneAction.SET_VOLUME -> system.setVolume(typed as? VolumeArgsData ?: VolumeArgsData())
            PhoneAction.OPEN_APP -> apps.openApp(typed as? OpenAppArgsData ?: OpenAppArgsData())
            PhoneAction.OPEN_URL -> apps.openUrl(typed as? OpenUrlArgsData ?: OpenUrlArgsData())
            PhoneAction.TAKE_PHOTO -> capture.takePhoto()
            PhoneAction.SCREENSHOT -> capture.screenshot()
            PhoneAction.DEVICE_STATUS -> system.deviceStatus()
            PhoneAction.LOCATION ->
                location.location(typed as? LocationArgsData ?: LocationArgsData())
            PhoneAction.LIST_REMINDERS -> reminders.listReminders()
            PhoneAction.CANCEL_REMINDER ->
                reminders.cancelReminder(typed as? CancelReminderArgsData ?: CancelReminderArgsData())
            PhoneAction.LIST_NOTIFICATIONS ->
                notifications.listNotifications(typed as? ListNotificationsArgsData ?: ListNotificationsArgsData())
            PhoneAction.READ_SMS -> notifications.readSms(typed as? ReadSmsArgsData ?: ReadSmsArgsData())
            PhoneAction.CALENDAR_EVENTS ->
                calendar.calendarEvents(typed as? CalendarArgsData ?: CalendarArgsData())
            PhoneAction.CREATE_EVENT ->
                calendar.createEvent(typed as? CalendarCreateArgsData ?: CalendarCreateArgsData())
            PhoneAction.UPDATE_EVENT ->
                calendar.updateEvent(typed as? CalendarUpdateArgsData ?: CalendarUpdateArgsData())
            PhoneAction.DELETE_EVENT ->
                calendar.deleteEvent(typed as? CalendarDeleteArgsData ?: CalendarDeleteArgsData())
            PhoneAction.UNDO_EVENT_DELETE ->
                calendar.undoDelete(typed as? CalendarUndoArgsData ?: CalendarUndoArgsData())
            PhoneAction.DISMISS_NOTIFICATION ->
                notifications.dismissNotification(typed as? DismissNotificationArgsData ?: DismissNotificationArgsData())
            PhoneAction.REPLY_NOTIFICATION ->
                notifications.replyNotification(typed as? ReplyNotificationArgsData ?: ReplyNotificationArgsData())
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
            onFailure = { failure -> done(confirmation.failure(failure.message)) },
        ) {
            confirmation.request(args, done)
        }

    }
}
