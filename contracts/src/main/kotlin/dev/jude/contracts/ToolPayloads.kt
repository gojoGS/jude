package dev.jude.contracts

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/**
 * Typed tool payloads for the phone channel.
 *
 * [DeviceCall.args] and [DeviceResult.data] stay [JsonObject]/[JsonElement] on the wire, exactly as
 * before. These types describe what each tool family actually carries, and [ToolWire] maps a tool
 * id to its serializer so the backend and the app can agree on one shape without changing a byte.
 *
 * A missing field decodes to the default below, matching how the phone has always treated an
 * absent key. Nullable fields mean "the producer only writes this key in some branches"; they are
 * omitted from JSON by [JudeJson] (`explicitNulls = false`).
 */
@Serializable
sealed interface ToolArgs

@Serializable
sealed interface ToolResult

/** One labelled row in a confirmation sheet. */
@Serializable
data class ToolField(val label: String = "", val value: String = "")

// ---------------------------------------------------------------------- args

@Serializable
data class SetTimerArgs(val seconds: Int = 0, val label: String = "") : ToolArgs

@Serializable
data class SetAlarmArgs(
    val hour: Int = -1,
    val minute: Int = -1,
    val label: String = "",
    val days: List<Int> = emptyList(),
) : ToolArgs

@Serializable
data class ReminderAddArgs(
    val text: String = "",
    val note: String = "",
    val kind: String = "task",
    val dueAt: String = "",
    val inMinutes: Int? = null,
    val days: List<Int> = emptyList(),
) : ToolArgs

@Serializable
data class ReminderListArgs(
    val filter: String = "all",
    val limit: Int? = null,
) : ToolArgs

/** Only the fields the caller sends change; null means "keep the current value". */
@Serializable
data class ReminderUpdateArgs(
    val id: Long = -1L,
    val text: String? = null,
    val note: String? = null,
    val dueAt: String? = null,
    val inMinutes: Int? = null,
    val days: List<Int>? = null,
    val done: Boolean? = null,
) : ToolArgs

@Serializable
data class ReminderDoneArgs(val id: Long = -1L, val done: Boolean = false) : ToolArgs

@Serializable
data class ControlTorchArgs(val on: Boolean = false) : ToolArgs

@Serializable
data class SetVolumeArgs(val stream: String = "", val percent: Int = -1) : ToolArgs

@Serializable
data class OpenAppArgs(val name: String = "") : ToolArgs

@Serializable
data class OpenUrlArgs(val url: String = "") : ToolArgs

@Serializable
data class LocationArgs(
    @SerialName("high_accuracy") val highAccuracy: Boolean = false,
) : ToolArgs

@Serializable
data class CalendarEventsArgs(
    val start: String = "",
    val end: String = "",
    val query: String = "",
    val limit: Int? = null,
    @SerialName("include_declined") val includeDeclined: Boolean = false,
) : ToolArgs

/** Device reads, reminder lists, media reads, Spotify status and transport take no arguments. */
@Serializable
data object NoArgs : ToolArgs

@Serializable
data class CancelReminderArgs(val id: Long = -1L) : ToolArgs

/** `create_event`: `end` or `durationMinutes`, never both. All-day values are dates. */
@Serializable
data class CreateEventArgs(
    val title: String = "",
    val start: String = "",
    val end: String = "",
    val durationMinutes: Int? = null,
    val location: String = "",
    val description: String = "",
    @SerialName("all_day") val allDay: Boolean = false,
    val calendarId: Long? = null,
    val calendarName: String = "",
    val attendees: String = "",
) : ToolArgs

/** Only the fields the caller sends change; null means "keep the current value". */
@Serializable
data class UpdateEventArgs(
    val id: Long = -1L,
    val title: String? = null,
    val start: String? = null,
    val end: String? = null,
    val durationMinutes: Int? = null,
    val location: String? = null,
    val description: String? = null,
) : ToolArgs

/** `scope` is "all" (default) or "single"; `instanceStart` picks one occurrence; `title` is for the sheet. */
@Serializable
data class DeleteEventArgs(
    val id: Long = -1L,
    val title: String = "",
    val scope: String = "",
    val instanceStart: Long? = null,
) : ToolArgs

/** [id] is the deleted event's original id, as `delete_event` returned it. */
@Serializable
data class UndoEventDeleteArgs(val id: Long = -1L) : ToolArgs

@Serializable
data class ListNotificationsArgs(val limit: Int? = null) : ToolArgs

@Serializable
data class ReadSmsArgs(
    val contact: String = "",
    val query: String = "",
    val limit: Int? = null,
) : ToolArgs

@Serializable
data class DismissNotificationArgs(val key: String = "") : ToolArgs

@Serializable
data class ReplyNotificationArgs(val key: String = "", val text: String = "") : ToolArgs

@Serializable
data class MediaControlArgs(val action: String = "") : ToolArgs

@Serializable
data class SetDndArgs(val mode: String = "") : ToolArgs

@Serializable
data class SearchContactsArgs(val query: String = "", val limit: Int? = null) : ToolArgs

@Serializable
data class CallContactArgs(val name: String = "", val number: String = "") : ToolArgs

@Serializable
data class ComposeSmsArgs(
    val name: String = "",
    val number: String = "",
    val body: String = "",
) : ToolArgs

@Serializable
data class ComposeEmailArgs(
    val to: String = "",
    val subject: String = "",
    val body: String = "",
) : ToolArgs

@Serializable
data class OpenMapsArgs(
    val query: String = "",
    val navigate: Boolean = false,
    val mode: String? = null,
) : ToolArgs

@Serializable
data class SpotifySearchArgs(
    val query: String = "",
    val type: String? = null,
    val limit: Int? = null,
) : ToolArgs

@Serializable
data class SpotifyPlayArgs(val query: String = "", val uri: String = "") : ToolArgs

@Serializable
data class SpotifyOpenArgs(val query: String = "") : ToolArgs

@Serializable
data class RequestConfirmationArgs(
    val title: String = "",
    val message: String = "",
    val kind: String = "",
    val fields: List<ToolField> = emptyList(),
    val note: String = "",
    val allowLabel: String = "",
) : ToolArgs

// ----------------------------------------------------------------- automations

/** One automation create call. Trigger and action are flat so the model can fill one schema. */
@Serializable
data class AutomationCreateArgs(
    val title: String = "",
    val trigger: String = "",
    val at: String = "",
    val repeat: String = "",
    val hour: Int? = null,
    val minute: Int? = null,
    val days: List<Int> = emptyList(),
    @SerialName("package") val packageName: String = "",
    val text: String = "",
    val plugged: Boolean? = null,
    @SerialName("battery_at_most") val batteryAtMost: Int? = null,
    val ssid: String = "",
    val connected: Boolean? = null,
    val leadMinutes: Int? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val radiusMeters: Int? = null,
    val enter: Boolean? = null,
    val label: String = "",
    val action: String = "",
    @SerialName("notification_title") val notificationTitle: String = "",
    @SerialName("notification_body") val notificationBody: String = "",
    val prompt: String = "",
    @SerialName("phone_tool") val phoneTool: String = "",
    @SerialName("phone_args") val phoneArgs: JsonObject? = null,
    val enabled: Boolean = true,
) : ToolArgs

/** Only supplied fields change; a supplied trigger or action replaces that whole half. */
@Serializable
data class AutomationUpdateArgs(
    val id: Long = -1L,
    val title: String? = null,
    val enabled: Boolean? = null,
    val trigger: String? = null,
    val at: String? = null,
    val repeat: String? = null,
    val hour: Int? = null,
    val minute: Int? = null,
    val days: List<Int>? = null,
    @SerialName("package") val packageName: String? = null,
    val text: String? = null,
    val plugged: Boolean? = null,
    @SerialName("battery_at_most") val batteryAtMost: Int? = null,
    val ssid: String? = null,
    val connected: Boolean? = null,
    val leadMinutes: Int? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val radiusMeters: Int? = null,
    val enter: Boolean? = null,
    val label: String? = null,
    val action: String? = null,
    @SerialName("notification_title") val notificationTitle: String? = null,
    @SerialName("notification_body") val notificationBody: String? = null,
    val prompt: String? = null,
    @SerialName("phone_tool") val phoneTool: String? = null,
    @SerialName("phone_args") val phoneArgs: JsonObject? = null,
) : ToolArgs

@Serializable
data class AutomationListArgs(val limit: Int? = null) : ToolArgs

@Serializable
data class AutomationPauseArgs(val id: Long = -1L, val paused: Boolean = true) : ToolArgs

@Serializable
data class AutomationDeleteArgs(val id: Long = -1L) : ToolArgs

// -------------------------------------------------------------------- results

/** `fields`/`title`/... are absent on the early failure results, which only carry `allowed`. */
@Serializable
data class ConfirmationResult(
    val allowed: Boolean = false,
    val title: String? = null,
    val message: String? = null,
    val kind: String? = null,
    val fields: List<ToolField>? = null,
    val note: String? = null,
    val allowLabel: String? = null,
) : ToolResult

@Serializable
data class TimerResult(
    val id: Long = 0L,
    val kind: String = "timer",
    val triggerAt: Long = 0L,
    val exact: Boolean = false,
    val notifications: Boolean = false,
) : ToolResult

@Serializable
data class AlarmResult(
    val id: Long = 0L,
    val kind: String = "alarm",
    val triggerAt: Long = 0L,
    val hour: Int = 0,
    val minute: Int = 0,
    val days: List<Int> = emptyList(),
    val exact: Boolean = false,
    val notifications: Boolean = false,
) : ToolResult

@Serializable
data class ReminderItem(
    val id: Long = 0L,
    val kind: String = "",
    val triggerAt: Long = 0L,
    val at: String = "",
    val label: String = "",
    val days: List<Int> = emptyList(),
)

@Serializable
data class RemindersResult(val reminders: List<ReminderItem> = emptyList()) : ToolResult

/** One reminder or task in `reminder_list`; timers stay on `list_reminders`. */
@Serializable
data class ReminderTaskItem(
    val id: Long = 0L,
    val text: String = "",
    val note: String = "",
    val dueAt: Long = 0L,
    val at: String = "",
    val kind: String = "",
    val done: Boolean = false,
)

@Serializable
data class ReminderListResult(val reminders: List<ReminderTaskItem> = emptyList()) : ToolResult

/** `reminder_add`, `reminder_update`, and `reminder_done` answer with the stored reminder. */
@Serializable
data class ReminderChangeResult(
    val id: Long = 0L,
    val text: String = "",
    val note: String = "",
    val dueAt: Long = 0L,
    val at: String = "",
    val kind: String = "",
    val done: Boolean = false,
) : ToolResult


@Serializable
data class TorchResult(val on: Boolean = false) : ToolResult

@Serializable
data class VolumeResult(
    val stream: String = "",
    val requestedPercent: Int = -1,
    val actualPercent: Int = -1,
    val verified: Boolean = false,
) : ToolResult

/** open_app returns `package`/`label`, `package`/`blocked`, or `candidates`. */
@Serializable
data class OpenAppResult(
    @SerialName("package") val packageName: String? = null,
    val label: String? = null,
    val blocked: Boolean? = null,
    val candidates: List<String>? = null,
) : ToolResult

@Serializable
data class OpenUrlResult(val url: String = "") : ToolResult

@Serializable
data class NotificationItem(
    val key: String = "",
    @SerialName("package") val packageName: String = "",
    val app: String = "",
    val title: String = "",
    val text: String = "",
    val postedAt: Long = 0L,
    val ongoing: Boolean = false,
    val clearable: Boolean = false,
)

@Serializable
data class NotificationsResult(
    val notifications: List<NotificationItem> = emptyList(),
    val total: Int? = null,
) : ToolResult

@Serializable
data class DismissNotificationResult(
    val key: String = "",
    @SerialName("package") val packageName: String = "",
    val app: String = "",
) : ToolResult

@Serializable
data class ReplyNotificationResult(
    val key: String = "",
    @SerialName("package") val packageName: String = "",
    val app: String = "",
) : ToolResult

@Serializable
data class MediaControls(
    val play: Boolean = false,
    val pause: Boolean = false,
    val next: Boolean = false,
    val previous: Boolean = false,
    val stop: Boolean = false,
)

@Serializable
data class MediaStatusResult(
    @SerialName("package") val packageName: String? = null,
    val app: String? = null,
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val playing: Boolean = false,
    val controls: MediaControls? = null,
) : ToolResult

@Serializable
data class MediaControlResult(
    val action: String = "",
    @SerialName("package") val packageName: String = "",
    val app: String = "",
    val playing: Boolean = false,
) : ToolResult

@Serializable
data class DndResult(
    val requested: String = "",
    val actual: String = "",
    val verified: Boolean = false,
) : ToolResult

@Serializable
data class ContactItem(
    val name: String = "",
    val phones: List<String> = emptyList(),
    val emails: List<String> = emptyList(),
)

@Serializable
data class ContactsResult(val contacts: List<ContactItem> = emptyList()) : ToolResult

@Serializable
data class CallResult(val name: String = "", val number: String = "") : ToolResult

@Serializable
data class RecipientCandidate(val name: String = "", val number: String = "")

/** An ambiguous recipient: no call/message starts until the model asks which one. */
@Serializable
data class RecipientCandidatesResult(
    val candidates: List<RecipientCandidate> = emptyList(),
) : ToolResult

@Serializable
data class ComposeSmsResult(val number: String = "", val hasBody: Boolean = false) : ToolResult

@Serializable
data class ComposeEmailResult(
    val to: String = "",
    val hasSubject: Boolean = false,
    val hasBody: Boolean = false,
) : ToolResult

@Serializable
data class MapsResult(
    val query: String = "",
    val navigate: Boolean? = null,
    val mode: String? = null,
) : ToolResult

@Serializable
data class SpotifyDevice(
    val id: String = "",
    val name: String = "",
    val type: String = "",
    val volumePercent: Int = 0,
)

@Serializable
data class SpotifyStatusResult(
    val configured: Boolean = false,
    val authenticated: Boolean = false,
    val activeDevice: SpotifyDevice? = null,
    val track: String = "",
    val artist: String = "",
    val album: String = "",
    val uri: String = "",
    val playing: Boolean = false,
) : ToolResult

@Serializable
data class SpotifyHit(
    val type: String = "",
    val name: String = "",
    val artist: String = "",
    val album: String = "",
    val uri: String = "",
    val id: String = "",
)

/** Connected search writes `type`/`count`/`results`; the app fallback writes `opened` instead. */
@Serializable
data class SpotifySearchResult(
    val configured: Boolean? = null,
    val authenticated: Boolean? = null,
    val query: String = "",
    val type: String? = null,
    val count: Int? = null,
    val results: List<SpotifyHit>? = null,
    val opened: Boolean? = null,
) : ToolResult

@Serializable
data class SpotifyOpenResult(
    val opened: Boolean = false,
    @SerialName("package") val packageName: String? = null,
    val query: String? = null,
    val configured: Boolean? = null,
    val authenticated: Boolean? = null,
) : ToolResult

@Serializable
data class SpotifyPlaybackResult(
    val playing: Boolean = false,
    val track: String = "",
    val artist: String = "",
    val album: String = "",
    val uri: String = "",
    val activeDevice: SpotifyDevice? = null,
    val action: String? = null,
    val requestedUri: String? = null,
    val requestedType: String? = null,
    val verified: Boolean? = null,
) : ToolResult

@Serializable
data class SmsMessageItem(
    val from: String = "",
    val text: String = "",
    val at: Long = 0L,
    val time: String = "",
)

@Serializable
data class SmsConversationItem(
    val from: String = "",
    val lastAt: Long = 0L,
    val time: String = "",
    val count: Int = 0,
)

@Serializable
data class SmsResult(
    val messages: List<SmsMessageItem> = emptyList(),
    val conversations: List<SmsConversationItem> = emptyList(),
    val matched: Int = 0,
    val total: Int = 0,
    val source: String = "",
    val note: String? = null,
    val shown: Int? = null,
) : ToolResult

@Serializable
data class CaptureResult(
    @SerialName("awaiting_capture") val awaitingCapture: String? = null,
    @SerialName("awaiting_consent") val awaitingConsent: String? = null,
) : ToolResult

@Serializable
data class LocationResult(
    val available: Boolean = false,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val accuracyMeters: Int? = null,
    val provider: String? = null,
    val fixAgeSeconds: Long? = null,
    val fixTime: Long? = null,
    val fresh: Boolean? = null,
    val fromFreshRequest: Boolean? = null,
    val address: String? = null,
    val addressAvailable: Boolean? = null,
    val highAccuracy: Boolean = false,
    val permission: Boolean? = null,
    val precise: Boolean? = null,
    val locationEnabled: Boolean? = null,
    val providers: List<String>? = null,
) : ToolResult

@Serializable
data class CalendarEventItem(
    val title: String = "",
    val start: String = "",
    val end: String = "",
    val startAt: Long = 0L,
    val endAt: Long = 0L,
    val allDay: Boolean = false,
    val location: String = "",
    val calendar: String = "",
    val organizer: String = "",
    val selfStatus: String = "",
    /** The provider event id; `update_event` and `delete_event` take it back. */
    val id: Long = 0L,
)

@Serializable
data class CalendarEventsResult(
    val events: List<CalendarEventItem> = emptyList(),
    val count: Int = 0,
    val matched: Int = 0,
    val calendars: Int = 0,
    val timezone: String = "",
    val windowStart: String = "",
    val windowEnd: String = "",
    val windowStartAt: Long = 0L,
    val windowEndAt: Long = 0L,
    val truncated: Boolean = false,
) : ToolResult

/** One calendar write. [undoUntil] is set only for a whole-event delete. [invitesSent] stays false:
 * attendee rows queue the invite, but the calendar app sends it on its next sync. */
@Serializable
data class CalendarWriteResult(
    val id: Long = 0L,
    val title: String = "",
    val action: String = "",
    val start: String = "",
    val end: String = "",
    val startAt: Long = 0L,
    val endAt: Long = 0L,
    val allDay: Boolean = false,
    val calendar: String = "",
    val calendarId: Long = 0L,
    val undoUntil: Long? = null,
    val invitesSent: Boolean = false,
    val note: String = "",
) : ToolResult

@Serializable
data class NetworkInfo(val transport: String = "", val validated: Boolean = false)

@Serializable
data class VolumeLevels(
    val media: Int = 0,
    val ring: Int = 0,
    val alarm: Int = 0,
    val notification: Int = 0,
)

@Serializable
data class DeviceStatusResult(
    val time: String = "",
    val timezone: String = "",
    val batteryPercent: Int? = null,
    val charging: Boolean? = null,
    val network: NetworkInfo? = null,
    val volumes: VolumeLevels? = null,
    val ringerMode: String? = null,
    val dndAccess: Boolean? = null,
    val dnd: String? = null,
    val notificationAccess: Boolean = false,
    val contactsAccess: Boolean = false,
    val callAccess: Boolean = false,
    val screenOn: Boolean = true,
    val device: String = "",
    val androidVersion: String = "",
    val sdkInt: Int = 0,
    val appVersion: String = "",
    val appVersionCode: Int = 0,
    val locale: String = "",
    val actionsEnabled: Boolean = false,
    val backgroundBridge: Boolean = false,
    val reminders: Int = 0,
) : ToolResult

/** One automation as the phone reports it; [trigger] and [action] are already human summaries. */
@Serializable
data class AutomationItem(
    val id: Long = 0L,
    val title: String = "",
    val enabled: Boolean = false,
    val trigger: String = "",
    val action: String = "",
    val lastRunAt: Long = 0L,
    val lastStatus: String = "",
)

@Serializable
data class AutomationListResult(
    val automations: List<AutomationItem> = emptyList(),
) : ToolResult

/** create, update, pause, and delete answer with the stored row. */
@Serializable
data class AutomationChangeResult(
    val id: Long = 0L,
    val title: String = "",
    val enabled: Boolean = false,
    val trigger: String = "",
    val action: String = "",
    val lastRunAt: Long = 0L,
    val lastStatus: String = "",
) : ToolResult

/**
 * One webhook firing. The tool id is [AutomationHook.TOOL], which is not a model-facing tool; only
 * the backend's hook route sends it. [text] is optional turn context for a prompt action.
 */
@Serializable
data class AutomationHookArgs(
    val id: Long = -1L,
    val text: String = "",
) : ToolArgs

/** [code] is one of the [AutomationHook] constants; [status] is the row's status after the firing. */
@Serializable
data class AutomationHookResult(
    val accepted: Boolean = false,
    val code: String = "",
    val status: String = "",
    val message: String = "",
) : ToolResult

/**
 * The tool id is the discriminator. Both maps are explicit so an unknown tool (a newer backend,
 * an older phone) decodes to `null` instead of a guessed shape.
 */
object ToolWire {
    private val argsByTool: Map<String, KSerializer<out ToolArgs>> = mapOf(
        "set_timer" to SetTimerArgs.serializer(),
        "set_alarm" to SetAlarmArgs.serializer(),
        "reminder_add" to ReminderAddArgs.serializer(),
        "reminder_list" to ReminderListArgs.serializer(),
        "reminder_update" to ReminderUpdateArgs.serializer(),
        "reminder_done" to ReminderDoneArgs.serializer(),
        "control_torch" to ControlTorchArgs.serializer(),
        "set_volume" to SetVolumeArgs.serializer(),
        "open_app" to OpenAppArgs.serializer(),
        "open_url" to OpenUrlArgs.serializer(),
        "take_photo" to NoArgs.serializer(),
        "screenshot" to NoArgs.serializer(),
        "location" to LocationArgs.serializer(),
        "calendar_events" to CalendarEventsArgs.serializer(),
        "create_event" to CreateEventArgs.serializer(),
        "update_event" to UpdateEventArgs.serializer(),
        "delete_event" to DeleteEventArgs.serializer(),
        "undo_event_delete" to UndoEventDeleteArgs.serializer(),
        "device_status" to NoArgs.serializer(),
        "list_reminders" to NoArgs.serializer(),
        "cancel_reminder" to CancelReminderArgs.serializer(),
        "list_notifications" to ListNotificationsArgs.serializer(),
        "read_sms" to ReadSmsArgs.serializer(),
        "dismiss_notification" to DismissNotificationArgs.serializer(),
        "reply_notification" to ReplyNotificationArgs.serializer(),
        "media_status" to NoArgs.serializer(),
        "media_control" to MediaControlArgs.serializer(),
        "set_dnd" to SetDndArgs.serializer(),
        "search_contacts" to SearchContactsArgs.serializer(),
        "call_contact" to CallContactArgs.serializer(),
        "compose_sms" to ComposeSmsArgs.serializer(),
        "compose_email" to ComposeEmailArgs.serializer(),
        "open_maps" to OpenMapsArgs.serializer(),
        "spotify_status" to NoArgs.serializer(),
        "spotify_search" to SpotifySearchArgs.serializer(),
        "spotify_play" to SpotifyPlayArgs.serializer(),
        "spotify_pause" to NoArgs.serializer(),
        "spotify_next" to NoArgs.serializer(),
        "spotify_previous" to NoArgs.serializer(),
        "spotify_open" to SpotifyOpenArgs.serializer(),
        "request_confirmation" to RequestConfirmationArgs.serializer(),
        "automation_create" to AutomationCreateArgs.serializer(),
        "automation_list" to AutomationListArgs.serializer(),
        "automation_update" to AutomationUpdateArgs.serializer(),
        "automation_pause" to AutomationPauseArgs.serializer(),
        "automation_delete" to AutomationDeleteArgs.serializer(),
        AutomationHook.TOOL to AutomationHookArgs.serializer(),
    )

    private val resultsByTool: Map<String, KSerializer<out ToolResult>> = mapOf(
        "request_confirmation" to ConfirmationResult.serializer(),
        "set_timer" to TimerResult.serializer(),
        "set_alarm" to AlarmResult.serializer(),
        "reminder_add" to ReminderChangeResult.serializer(),
        "reminder_list" to ReminderListResult.serializer(),
        "reminder_update" to ReminderChangeResult.serializer(),
        "reminder_done" to ReminderChangeResult.serializer(),
        "list_reminders" to RemindersResult.serializer(),
        "control_torch" to TorchResult.serializer(),
        "set_volume" to VolumeResult.serializer(),
        "open_app" to OpenAppResult.serializer(),
        "open_url" to OpenUrlResult.serializer(),
        "take_photo" to CaptureResult.serializer(),
        "screenshot" to CaptureResult.serializer(),
        "location" to LocationResult.serializer(),
        "calendar_events" to CalendarEventsResult.serializer(),
        "create_event" to CalendarWriteResult.serializer(),
        "update_event" to CalendarWriteResult.serializer(),
        "delete_event" to CalendarWriteResult.serializer(),
        "undo_event_delete" to CalendarWriteResult.serializer(),
        "list_notifications" to NotificationsResult.serializer(),
        "dismiss_notification" to DismissNotificationResult.serializer(),
        "reply_notification" to ReplyNotificationResult.serializer(),
        "media_status" to MediaStatusResult.serializer(),
        "media_control" to MediaControlResult.serializer(),
        "set_dnd" to DndResult.serializer(),
        "search_contacts" to ContactsResult.serializer(),
        "call_contact" to CallResult.serializer(),
        "compose_sms" to ComposeSmsResult.serializer(),
        "compose_email" to ComposeEmailResult.serializer(),
        "open_maps" to MapsResult.serializer(),
        "spotify_status" to SpotifyStatusResult.serializer(),
        "spotify_search" to SpotifySearchResult.serializer(),
        "spotify_play" to SpotifyPlaybackResult.serializer(),
        "spotify_pause" to SpotifyPlaybackResult.serializer(),
        "spotify_next" to SpotifyPlaybackResult.serializer(),
        "spotify_previous" to SpotifyPlaybackResult.serializer(),
        "spotify_open" to SpotifyOpenResult.serializer(),
        "read_sms" to SmsResult.serializer(),
        "device_status" to DeviceStatusResult.serializer(),
        // Ambiguous recipients are a failure branch of both tools.
        "call_contact_candidates" to RecipientCandidatesResult.serializer(),
        "compose_sms_candidates" to RecipientCandidatesResult.serializer(),
        "automation_create" to AutomationChangeResult.serializer(),
        "automation_list" to AutomationListResult.serializer(),
        "automation_update" to AutomationChangeResult.serializer(),
        "automation_pause" to AutomationChangeResult.serializer(),
        "automation_delete" to AutomationChangeResult.serializer(),
        AutomationHook.TOOL to AutomationHookResult.serializer(),
    )

    fun argsSerializer(tool: String): KSerializer<out ToolArgs>? = argsByTool[tool]

    fun resultSerializer(tool: String): KSerializer<out ToolResult>? = resultsByTool[tool]

    fun decodeArgs(tool: String, element: JsonElement): ToolArgs? {
        val serializer = argsByTool[tool] ?: return null
        return JudeJson.decodeFromJsonElement(serializer, element)
    }

    fun decodeResult(tool: String, element: JsonElement?): ToolResult? {
        if (element == null) return null
        val serializer = resultsByTool[tool] ?: return null
        return JudeJson.decodeFromJsonElement(serializer, element)
    }

    // Exhaustive dispatch over the sealed tool args: one branch per payload, no branching logic.
    @Suppress("CyclomaticComplexMethod")
    fun encodeArgs(value: ToolArgs): JsonObject = when (value) {
        is SetTimerArgs -> encode(SetTimerArgs.serializer(), value)
        is SetAlarmArgs -> encode(SetAlarmArgs.serializer(), value)
        is ReminderAddArgs -> encode(ReminderAddArgs.serializer(), value)
        is ReminderListArgs -> encode(ReminderListArgs.serializer(), value)
        is ReminderUpdateArgs -> encode(ReminderUpdateArgs.serializer(), value)
        is ReminderDoneArgs -> encode(ReminderDoneArgs.serializer(), value)
        is ControlTorchArgs -> encode(ControlTorchArgs.serializer(), value)
        is SetVolumeArgs -> encode(SetVolumeArgs.serializer(), value)
        is OpenAppArgs -> encode(OpenAppArgs.serializer(), value)
        is OpenUrlArgs -> encode(OpenUrlArgs.serializer(), value)
        is LocationArgs -> encode(LocationArgs.serializer(), value)
        is CalendarEventsArgs -> encode(CalendarEventsArgs.serializer(), value)
        is CreateEventArgs -> encode(CreateEventArgs.serializer(), value)
        is UpdateEventArgs -> encode(UpdateEventArgs.serializer(), value)
        is DeleteEventArgs -> encode(DeleteEventArgs.serializer(), value)
        is UndoEventDeleteArgs -> encode(UndoEventDeleteArgs.serializer(), value)
        is NoArgs -> encode(NoArgs.serializer(), value)
        is CancelReminderArgs -> encode(CancelReminderArgs.serializer(), value)
        is ListNotificationsArgs -> encode(ListNotificationsArgs.serializer(), value)
        is ReadSmsArgs -> encode(ReadSmsArgs.serializer(), value)
        is DismissNotificationArgs -> encode(DismissNotificationArgs.serializer(), value)
        is ReplyNotificationArgs -> encode(ReplyNotificationArgs.serializer(), value)
        is MediaControlArgs -> encode(MediaControlArgs.serializer(), value)
        is SetDndArgs -> encode(SetDndArgs.serializer(), value)
        is SearchContactsArgs -> encode(SearchContactsArgs.serializer(), value)
        is CallContactArgs -> encode(CallContactArgs.serializer(), value)
        is ComposeSmsArgs -> encode(ComposeSmsArgs.serializer(), value)
        is ComposeEmailArgs -> encode(ComposeEmailArgs.serializer(), value)
        is OpenMapsArgs -> encode(OpenMapsArgs.serializer(), value)
        is SpotifySearchArgs -> encode(SpotifySearchArgs.serializer(), value)
        is SpotifyPlayArgs -> encode(SpotifyPlayArgs.serializer(), value)
        is SpotifyOpenArgs -> encode(SpotifyOpenArgs.serializer(), value)
        is RequestConfirmationArgs -> encode(RequestConfirmationArgs.serializer(), value)
        is AutomationCreateArgs -> encode(AutomationCreateArgs.serializer(), value)
        is AutomationUpdateArgs -> encode(AutomationUpdateArgs.serializer(), value)
        is AutomationListArgs -> encode(AutomationListArgs.serializer(), value)
        is AutomationPauseArgs -> encode(AutomationPauseArgs.serializer(), value)
        is AutomationDeleteArgs -> encode(AutomationDeleteArgs.serializer(), value)
        is AutomationHookArgs -> encode(AutomationHookArgs.serializer(), value)
    }

    // Exhaustive dispatch over the sealed tool results: one branch per payload.
    @Suppress("CyclomaticComplexMethod")
    fun encodeResult(value: ToolResult): JsonObject = when (value) {
        is ConfirmationResult -> encode(ConfirmationResult.serializer(), value)
        is TimerResult -> encode(TimerResult.serializer(), value)
        is AlarmResult -> encode(AlarmResult.serializer(), value)
        is ReminderListResult -> encode(ReminderListResult.serializer(), value)
        is ReminderChangeResult -> encode(ReminderChangeResult.serializer(), value)
        is RemindersResult -> encode(RemindersResult.serializer(), value)
        is TorchResult -> encode(TorchResult.serializer(), value)
        is VolumeResult -> encode(VolumeResult.serializer(), value)
        is OpenAppResult -> encode(OpenAppResult.serializer(), value)
        is OpenUrlResult -> encode(OpenUrlResult.serializer(), value)
        is CaptureResult -> encode(CaptureResult.serializer(), value)
        is LocationResult -> encode(LocationResult.serializer(), value)
        is CalendarEventsResult -> encode(CalendarEventsResult.serializer(), value)
        is CalendarWriteResult -> encode(CalendarWriteResult.serializer(), value)
        is NotificationsResult -> encode(NotificationsResult.serializer(), value)
        is DismissNotificationResult -> encode(DismissNotificationResult.serializer(), value)
        is ReplyNotificationResult -> encode(ReplyNotificationResult.serializer(), value)
        is MediaStatusResult -> encode(MediaStatusResult.serializer(), value)
        is MediaControlResult -> encode(MediaControlResult.serializer(), value)
        is DndResult -> encode(DndResult.serializer(), value)
        is ContactsResult -> encode(ContactsResult.serializer(), value)
        is CallResult -> encode(CallResult.serializer(), value)
        is RecipientCandidatesResult -> encode(RecipientCandidatesResult.serializer(), value)
        is ComposeSmsResult -> encode(ComposeSmsResult.serializer(), value)
        is ComposeEmailResult -> encode(ComposeEmailResult.serializer(), value)
        is MapsResult -> encode(MapsResult.serializer(), value)
        is SpotifyStatusResult -> encode(SpotifyStatusResult.serializer(), value)
        is SpotifySearchResult -> encode(SpotifySearchResult.serializer(), value)
        is SpotifyOpenResult -> encode(SpotifyOpenResult.serializer(), value)
        is SpotifyPlaybackResult -> encode(SpotifyPlaybackResult.serializer(), value)
        is SmsResult -> encode(SmsResult.serializer(), value)
        is DeviceStatusResult -> encode(DeviceStatusResult.serializer(), value)
        is AutomationListResult -> encode(AutomationListResult.serializer(), value)
        is AutomationChangeResult -> encode(AutomationChangeResult.serializer(), value)
        is AutomationHookResult -> encode(AutomationHookResult.serializer(), value)
    }

    private fun <T> encode(serializer: KSerializer<T>, value: T): JsonObject =
        JudeJson.encodeToJsonElement(serializer, value).jsonObject
}
