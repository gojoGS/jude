package dev.jude.assistant

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Typed view of the phone tool wire payloads.
 *
 * The app deliberately does not carry kotlinx.serialization, so the shared contract types cannot
 * be used at runtime here. These classes mirror `dev.jude.contracts.ToolArgs`/`ToolResult`; both
 * sides are pinned to the same literal keys in tests. [ToolPayloads] is the only place that reads
 * or writes those keys, so a new field can never be parsed in one file and written in another.
 */
sealed interface ToolArgs

sealed interface ToolResult

data class ToolField(val label: String, val value: String)

/** One SSE event on `GET /device/stream`; only `call` events carry a tool payload. */
data class ToolCall(
    val type: String = "",
    val callId: String = "",
    val tool: String = "",
    val args: JSONObject = JSONObject(),
    val confirm: Boolean = false,
)

// ---------------------------------------------------------------------- args

data class TimerArgsData(val seconds: Int = 0, val label: String = "") : ToolArgs

data class AlarmArgsData(
    val hour: Int = -1,
    val minute: Int = -1,
    val label: String = "",
    val days: List<Int> = emptyList(),
) : ToolArgs

data class ReminderAddArgsData(
    val text: String = "",
    val note: String = "",
    val kind: String = "task",
    val dueAt: String = "",
    val inMinutes: Int? = null,
    val days: List<Int> = emptyList(),
) : ToolArgs

data class ReminderListArgsData(
    val filter: String = "all",
    val limit: Int? = null,
) : ToolArgs

/** Null means the caller did not send the field, so the stored value is kept. */
data class ReminderUpdateArgsData(
    val id: Long = -1L,
    val text: String? = null,
    val note: String? = null,
    val dueAt: String? = null,
    val inMinutes: Int? = null,
    val days: List<Int>? = null,
    val done: Boolean? = null,
) : ToolArgs

data class ReminderDoneArgsData(val id: Long = -1L, val done: Boolean = false) : ToolArgs

data class TorchArgsData(val on: Boolean = false) : ToolArgs

data class VolumeArgsData(val stream: String = "", val percent: Int = -1) : ToolArgs

data class OpenAppArgsData(val name: String = "") : ToolArgs

data class OpenUrlArgsData(val url: String = "") : ToolArgs

data class LocationArgsData(val highAccuracy: Boolean = false) : ToolArgs

data class CalendarArgsData(
    val start: String = "",
    val end: String = "",
    val query: String = "",
    val limit: Int? = null,
    val includeDeclined: Boolean = false,
) : ToolArgs

/** `end` or `durationMinutes`, never both; an all-day event uses dates. */
data class CalendarCreateArgsData(
    val title: String = "",
    val start: String = "",
    val end: String = "",
    val durationMinutes: Int? = null,
    val location: String = "",
    val description: String = "",
    val allDay: Boolean = false,
    val calendarId: Long? = null,
    val calendarName: String = "",
    val attendees: String = "",
) : ToolArgs

/** Null means the caller did not send the field, so the stored value is kept. */
data class CalendarUpdateArgsData(
    val id: Long = -1L,
    val title: String? = null,
    val start: String? = null,
    val end: String? = null,
    val durationMinutes: Int? = null,
    val location: String? = null,
    val description: String? = null,
) : ToolArgs

data class CalendarDeleteArgsData(
    val id: Long = -1L,
    val title: String = "",
    val scope: String = "",
) : ToolArgs

data class CalendarUndoArgsData(val id: Long = -1L) : ToolArgs

data object NoToolArgs : ToolArgs

data class CancelReminderArgsData(val id: Long = -1L) : ToolArgs

data class ListNotificationsArgsData(val limit: Int? = null) : ToolArgs

data class ReadSmsArgsData(
    val contact: String = "",
    val query: String = "",
    val limit: Int? = null,
) : ToolArgs

data class DismissNotificationArgsData(val key: String = "") : ToolArgs

data class ReplyNotificationArgsData(val key: String = "", val text: String = "") : ToolArgs

data class MediaControlArgsData(val action: String = "") : ToolArgs

data class SetDndArgsData(val mode: String = "") : ToolArgs

data class SearchContactsArgsData(val query: String = "", val limit: Int? = null) : ToolArgs

data class CallContactArgsData(val name: String = "", val number: String = "") : ToolArgs

data class ComposeSmsArgsData(
    val name: String = "",
    val number: String = "",
    val body: String = "",
) : ToolArgs

data class ComposeEmailArgsData(
    val to: String = "",
    val subject: String = "",
    val body: String = "",
) : ToolArgs

data class OpenMapsArgsData(
    val query: String = "",
    val navigate: Boolean = false,
    val mode: String = "",
) : ToolArgs

data class SpotifySearchArgsData(
    val query: String = "",
    val type: String = "",
    val limit: Int? = null,
) : ToolArgs

data class SpotifyPlayArgsData(val query: String = "", val uri: String = "") : ToolArgs

data class SpotifyOpenArgsData(val query: String = "") : ToolArgs

data class ConfirmationArgsData(
    val title: String = "",
    val message: String = "",
    val kind: String = "",
    val fields: List<ToolField> = emptyList(),
    val note: String = "",
    val allowLabel: String = "",
) : ToolArgs

data class AutomationCreateArgsData(
    val title: String = "",
    val trigger: String = "",
    val at: String = "",
    val repeat: String = "",
    val hour: Int? = null,
    val minute: Int? = null,
    val days: List<Int> = emptyList(),
    val packageName: String = "",
    val text: String = "",
    val plugged: Boolean? = null,
    val batteryAtMost: Int? = null,
    val ssid: String = "",
    val connected: Boolean? = null,
    val leadMinutes: Int? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val radiusMeters: Int? = null,
    val enter: Boolean? = null,
    val label: String = "",
    val action: String = "",
    val notificationTitle: String = "",
    val notificationBody: String = "",
    val prompt: String = "",
    val phoneTool: String = "",
    val phoneArgs: JSONObject? = null,
    val enabled: Boolean = true,
) : ToolArgs

/** Null means the caller did not send the field, so the stored value is kept. */
data class AutomationUpdateArgsData(
    val id: Long = -1L,
    val title: String? = null,
    val enabled: Boolean? = null,
    val trigger: String? = null,
    val at: String? = null,
    val repeat: String? = null,
    val hour: Int? = null,
    val minute: Int? = null,
    val days: List<Int>? = null,
    val packageName: String? = null,
    val text: String? = null,
    val plugged: Boolean? = null,
    val batteryAtMost: Int? = null,
    val ssid: String? = null,
    val connected: Boolean? = null,
    val leadMinutes: Int? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val radiusMeters: Int? = null,
    val enter: Boolean? = null,
    val label: String? = null,
    val action: String? = null,
    val notificationTitle: String? = null,
    val notificationBody: String? = null,
    val prompt: String? = null,
    val phoneTool: String? = null,
    val phoneArgs: JSONObject? = null,
) : ToolArgs

data class AutomationListArgsData(val limit: Int? = null) : ToolArgs

data class AutomationPauseArgsData(val id: Long = -1L, val paused: Boolean = true) : ToolArgs

data class AutomationDeleteArgsData(val id: Long = -1L) : ToolArgs

// -------------------------------------------------------------------- results

data class ConfirmationResultData(
    val allowed: Boolean = false,
    val title: String? = null,
    val message: String? = null,
    val kind: String? = null,
    val fields: List<ToolField>? = null,
    val note: String? = null,
    val allowLabel: String? = null,
) : ToolResult

data class TimerResultData(
    val id: Long = 0L,
    val kind: String = "timer",
    val triggerAt: Long = 0L,
    val exact: Boolean = false,
    val notifications: Boolean = false,
) : ToolResult

data class AlarmResultData(
    val id: Long = 0L,
    val kind: String = "alarm",
    val triggerAt: Long = 0L,
    val hour: Int = 0,
    val minute: Int = 0,
    val days: List<Int> = emptyList(),
    val exact: Boolean = false,
    val notifications: Boolean = false,
) : ToolResult

data class ReminderItemData(
    val id: Long,
    val kind: String,
    val triggerAt: Long,
    val at: String,
    val label: String,
    val days: List<Int>,
)

data class RemindersResultData(val reminders: List<ReminderItemData>) : ToolResult

data class ReminderTaskData(
    val id: Long,
    val text: String,
    val note: String,
    val dueAt: Long,
    val at: String,
    val kind: String,
    val done: Boolean,
)

data class ReminderListResultData(val reminders: List<ReminderTaskData>) : ToolResult

data class ReminderChangeResultData(
    val id: Long,
    val text: String,
    val note: String,
    val dueAt: Long,
    val at: String,
    val kind: String,
    val done: Boolean,
) : ToolResult

data class TorchResultData(val on: Boolean = false) : ToolResult

data class VolumeResultData(
    val stream: String = "",
    val requestedPercent: Int = -1,
    val actualPercent: Int = -1,
    val verified: Boolean = false,
) : ToolResult

data class AppOpenedResultData(val packageName: String = "", val label: String = "") : ToolResult

data class AppBlockedResultData(val packageName: String = "", val blocked: Boolean = true) : ToolResult

data class AppChoicesResultData(val candidates: List<String>) : ToolResult

data class LinkResultData(val url: String = "") : ToolResult

data class NotificationItemData(
    val key: String,
    val packageName: String,
    val app: String,
    val title: String,
    val text: String,
    val postedAt: Long,
    val ongoing: Boolean,
    val clearable: Boolean,
)

data class NotificationsResultData(
    val notifications: List<NotificationItemData>,
    val total: Int? = null,
) : ToolResult

data class DismissedResultData(
    val key: String = "",
    val packageName: String = "",
    val app: String = "",
) : ToolResult

data class ReplyNotificationResultData(
    val key: String = "",
    val packageName: String = "",
    val app: String = "",
) : ToolResult

data class MediaControlsData(
    val play: Boolean = false,
    val pause: Boolean = false,
    val next: Boolean = false,
    val previous: Boolean = false,
    val stop: Boolean = false,
)

data class MediaStatusResultData(
    val packageName: String? = null,
    val app: String? = null,
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val playing: Boolean = false,
    val controls: MediaControlsData? = null,
) : ToolResult

data class MediaControlResultData(
    val action: String = "",
    val packageName: String = "",
    val app: String = "",
    val playing: Boolean = false,
) : ToolResult

data class DndResultData(
    val requested: String = "",
    val actual: String = "",
    val verified: Boolean = false,
) : ToolResult

data class ContactItemData(val name: String, val phones: List<String>, val emails: List<String>)

data class ContactsResultData(val contacts: List<ContactItemData>) : ToolResult

data class CallResultData(val name: String = "", val number: String = "") : ToolResult

data class RecipientCandidateData(val name: String, val number: String)

data class RecipientsResultData(val candidates: List<RecipientCandidateData>) : ToolResult

data class ComposedSmsResultData(val number: String = "", val hasBody: Boolean = false) : ToolResult

data class ComposedEmailResultData(
    val to: String = "",
    val hasSubject: Boolean = false,
    val hasBody: Boolean = false,
) : ToolResult

data class MapsResultData(
    val query: String = "",
    val navigate: Boolean? = null,
    val mode: String? = null,
) : ToolResult

data class SpotifyDeviceData(
    val id: String = "",
    val name: String = "",
    val type: String = "",
    val volumePercent: Int = 0,
)

data class SpotifyStatusResultData(
    val configured: Boolean = false,
    val authenticated: Boolean = false,
    val activeDevice: SpotifyDeviceData? = null,
    val track: String = "",
    val artist: String = "",
    val album: String = "",
    val uri: String = "",
    val playing: Boolean = false,
) : ToolResult

data class SpotifyHitData(
    val type: String = "",
    val name: String = "",
    val artist: String = "",
    val album: String = "",
    val uri: String = "",
    val id: String = "",
)

data class SpotifySearchResultData(
    val configured: Boolean? = null,
    val authenticated: Boolean? = null,
    val query: String = "",
    val type: String? = null,
    val count: Int? = null,
    val results: List<SpotifyHitData>? = null,
    val opened: Boolean? = null,
) : ToolResult

data class SpotifyOpenResultData(
    val opened: Boolean = false,
    val packageName: String? = null,
    val query: String? = null,
    val configured: Boolean? = null,
    val authenticated: Boolean? = null,
) : ToolResult

data class SpotifyPlaybackResultData(
    val playing: Boolean = false,
    val track: String = "",
    val artist: String = "",
    val album: String = "",
    val uri: String = "",
    val activeDevice: SpotifyDeviceData? = null,
    val action: String? = null,
    val requestedUri: String? = null,
    val requestedType: String? = null,
    val verified: Boolean? = null,
) : ToolResult

data class SmsMessageData(val from: String, val text: String, val at: Long, val time: String)

data class SmsConversationData(val from: String, val lastAt: Long, val time: String, val count: Int)

data class SmsResultData(
    val messages: List<SmsMessageData>,
    val conversations: List<SmsConversationData>,
    val matched: Int = 0,
    val total: Int = 0,
    val source: String = "",
    val note: String? = null,
    val shown: Int? = null,
) : ToolResult

data class NetworkData(val transport: String, val validated: Boolean)

data class VolumeLevelsData(val media: Int, val ring: Int, val alarm: Int, val notification: Int)

data class CaptureResultData(
    val awaitingCapture: String? = null,
    val awaitingConsent: String? = null,
) : ToolResult

data class LocationResultData(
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

data class CalendarEventItemData(
    val title: String,
    val start: String,
    val end: String,
    val startAt: Long,
    val endAt: Long,
    val allDay: Boolean,
    val location: String,
    val calendar: String,
    val organizer: String,
    val selfStatus: String,
    val id: Long = 0L,
)

data class CalendarResultData(
    val events: List<CalendarEventItemData> = emptyList(),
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

/** One calendar write; [action] is created, updated, deleted, or restored. */
data class CalendarWriteResultData(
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

data class DeviceStatusResultData(
    val time: String = "",
    val timezone: String = "",
    val batteryPercent: Int? = null,
    val charging: Boolean? = null,
    val network: NetworkData? = null,
    val volumes: VolumeLevelsData? = null,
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

data class AutomationItemData(
    val id: Long,
    val title: String,
    val enabled: Boolean,
    val trigger: String,
    val action: String,
    val lastRunAt: Long,
    val lastStatus: String,
)

data class AutomationListResultData(val automations: List<AutomationItemData>) : ToolResult

data class AutomationChangeResultData(
    val id: Long,
    val title: String,
    val enabled: Boolean,
    val trigger: String,
    val action: String,
    val lastRunAt: Long,
    val lastStatus: String,
) : ToolResult

/** One webhook firing; the args and result shapes are pinned to contracts' AutomationHook*. */
data class AutomationHookArgsData(
    val id: Long = -1L,
    val text: String = "",
) : ToolArgs

data class AutomationHookResultData(
    val accepted: Boolean = false,
    val code: String = "",
    val status: String = "",
    val message: String = "",
) : ToolResult

/** The single tool-JSON codec. Every `optString`/`optInt`/`has` over tool JSON lives here. */
object ToolPayloads {

    fun call(event: JSONObject): ToolCall = ToolCall(
        type = text(event, "type"),
        callId = text(event, "callId"),
        tool = text(event, "tool"),
        args = event.optJSONObject("args") ?: JSONObject(),
        confirm = bool(event, "confirm", false),
    )

    fun args(tool: String, json: JSONObject): ToolArgs? = when (tool) {
        "set_timer" -> TimerArgsData(
            seconds = int(json, "seconds", 0),
            label = text(json, "label"),
        )
        "set_alarm" -> AlarmArgsData(
            hour = int(json, "hour", -1),
            minute = int(json, "minute", -1),
            label = text(json, "label"),
            days = intList(json, "days"),
        )
        "reminder_add" -> ReminderAddArgsData(
            text = text(json, "text"),
            note = text(json, "note"),
            kind = text(json, "kind", "task"),
            dueAt = text(json, "dueAt"),
            inMinutes = optionalInt(json, "inMinutes"),
            days = intList(json, "days"),
        )
        "reminder_list" -> ReminderListArgsData(
            filter = text(json, "filter", "all"),
            limit = optionalInt(json, "limit"),
        )
        "reminder_update" -> ReminderUpdateArgsData(
            id = long(json, "id", -1L),
            text = optionalText(json, "text"),
            note = optionalText(json, "note"),
            dueAt = optionalText(json, "dueAt"),
            inMinutes = optionalInt(json, "inMinutes"),
            days = if (has(json, "days")) intList(json, "days") else null,
            done = optionalBool(json, "done"),
        )
        "reminder_done" -> ReminderDoneArgsData(
            id = long(json, "id", -1L),
            done = bool(json, "done", false),
        )
        "control_torch" -> TorchArgsData(on = bool(json, "on", false))
        "set_volume" -> VolumeArgsData(
            stream = text(json, "stream"),
            percent = int(json, "percent", -1),
        )
        "open_app" -> OpenAppArgsData(name = text(json, "name"))
        "open_url" -> OpenUrlArgsData(url = text(json, "url"))
        "take_photo", "screenshot",
        "device_status", "list_reminders", "media_status", "spotify_status",
        "spotify_pause", "spotify_next", "spotify_previous",
        -> NoToolArgs
        "location" -> LocationArgsData(highAccuracy = bool(json, "high_accuracy", false))
        "calendar_events" -> CalendarArgsData(
            start = text(json, "start"),
            end = text(json, "end"),
            query = text(json, "query"),
            limit = optionalInt(json, "limit"),
            includeDeclined = bool(json, "include_declined", false),
        )
        "create_event" -> CalendarCreateArgsData(
            title = text(json, "title"),
            start = text(json, "start"),
            end = text(json, "end"),
            durationMinutes = optionalInt(json, "durationMinutes"),
            location = text(json, "location"),
            description = text(json, "description"),
            allDay = bool(json, "all_day", false),
            calendarId = optionalLong(json, "calendarId"),
            calendarName = text(json, "calendarName"),
            attendees = text(json, "attendees"),
        )
        "update_event" -> CalendarUpdateArgsData(
            id = long(json, "id", -1L),
            title = optionalText(json, "title"),
            start = optionalText(json, "start"),
            end = optionalText(json, "end"),
            durationMinutes = optionalInt(json, "durationMinutes"),
            location = optionalText(json, "location"),
            description = optionalText(json, "description"),
        )
        "delete_event" -> CalendarDeleteArgsData(
            id = long(json, "id", -1L),
            title = text(json, "title"),
            scope = text(json, "scope"),
        )
        "undo_event_delete" -> CalendarUndoArgsData(id = long(json, "id", -1L))
        "cancel_reminder" -> CancelReminderArgsData(id = long(json, "id", -1L))
        "list_notifications" -> ListNotificationsArgsData(limit = optionalInt(json, "limit"))
        "read_sms" -> ReadSmsArgsData(
            contact = text(json, "contact"),
            query = text(json, "query"),
            limit = optionalInt(json, "limit"),
        )
        "dismiss_notification" -> DismissNotificationArgsData(key = text(json, "key"))
        "reply_notification" -> ReplyNotificationArgsData(
            key = text(json, "key"),
            text = text(json, "text"),
        )
        "media_control" -> MediaControlArgsData(action = text(json, "action"))
        "set_dnd" -> SetDndArgsData(mode = text(json, "mode"))
        "search_contacts" -> SearchContactsArgsData(
            query = text(json, "query"),
            limit = optionalInt(json, "limit"),
        )
        "call_contact" -> CallContactArgsData(
            name = text(json, "name"),
            number = text(json, "number"),
        )
        "compose_sms" -> ComposeSmsArgsData(
            name = text(json, "name"),
            number = text(json, "number"),
            body = text(json, "body"),
        )
        "compose_email" -> ComposeEmailArgsData(
            to = text(json, "to"),
            subject = text(json, "subject"),
            body = text(json, "body"),
        )
        "open_maps" -> OpenMapsArgsData(
            query = text(json, "query"),
            navigate = bool(json, "navigate", false),
            mode = text(json, "mode"),
        )
        "spotify_search" -> SpotifySearchArgsData(
            query = text(json, "query"),
            type = text(json, "type"),
            limit = optionalInt(json, "limit"),
        )
        "spotify_play" -> SpotifyPlayArgsData(
            query = text(json, "query"),
            uri = text(json, "uri"),
        )
        "spotify_open" -> SpotifyOpenArgsData(query = text(json, "query"))
        "request_confirmation" -> ConfirmationArgsData(
            title = text(json, "title"),
            message = text(json, "message"),
            kind = text(json, "kind"),
            fields = fields(json),
            note = text(json, "note"),
            allowLabel = text(json, "allowLabel"),
        )
        "automation_create" -> AutomationCreateArgsData(
            title = text(json, "title"),
            trigger = text(json, "trigger"),
            at = text(json, "at"),
            repeat = text(json, "repeat"),
            hour = optionalInt(json, "hour"),
            minute = optionalInt(json, "minute"),
            days = intList(json, "days"),
            packageName = text(json, "package"),
            text = text(json, "text"),
            plugged = optionalBool(json, "plugged"),
            batteryAtMost = optionalInt(json, "battery_at_most"),
            ssid = text(json, "ssid"),
            connected = optionalBool(json, "connected"),
            leadMinutes = optionalInt(json, "leadMinutes"),
            latitude = optionalDouble(json, "latitude"),
            longitude = optionalDouble(json, "longitude"),
            radiusMeters = optionalInt(json, "radiusMeters"),
            enter = optionalBool(json, "enter"),
            label = text(json, "label"),
            action = text(json, "action"),
            notificationTitle = text(json, "notification_title"),
            notificationBody = text(json, "notification_body"),
            prompt = text(json, "prompt"),
            phoneTool = text(json, "phone_tool"),
            phoneArgs = json.optJSONObject("phone_args"),
            enabled = bool(json, "enabled", true),
        )
        "automation_update" -> AutomationUpdateArgsData(
            id = long(json, "id", -1L),
            title = optionalText(json, "title"),
            enabled = optionalBool(json, "enabled"),
            trigger = optionalText(json, "trigger"),
            at = optionalText(json, "at"),
            repeat = optionalText(json, "repeat"),
            hour = optionalInt(json, "hour"),
            minute = optionalInt(json, "minute"),
            days = if (has(json, "days")) intList(json, "days") else null,
            packageName = optionalText(json, "package"),
            text = optionalText(json, "text"),
            plugged = optionalBool(json, "plugged"),
            batteryAtMost = optionalInt(json, "battery_at_most"),
            ssid = optionalText(json, "ssid"),
            connected = optionalBool(json, "connected"),
            leadMinutes = optionalInt(json, "leadMinutes"),
            latitude = optionalDouble(json, "latitude"),
            longitude = optionalDouble(json, "longitude"),
            radiusMeters = optionalInt(json, "radiusMeters"),
            enter = optionalBool(json, "enter"),
            label = optionalText(json, "label"),
            action = optionalText(json, "action"),
            notificationTitle = optionalText(json, "notification_title"),
            notificationBody = optionalText(json, "notification_body"),
            prompt = optionalText(json, "prompt"),
            phoneTool = optionalText(json, "phone_tool"),
            phoneArgs = json.optJSONObject("phone_args"),
        )
        "automation_list" -> AutomationListArgsData(limit = optionalInt(json, "limit"))
        AutomationHook.TOOL -> AutomationHookArgsData(
            id = long(json, "id", -1L),
            text = text(json, "text"),
        )
        "automation_pause" -> AutomationPauseArgsData(
            id = long(json, "id", -1L),
            paused = bool(json, "paused", true),
        )
        "automation_delete" -> AutomationDeleteArgsData(id = long(json, "id", -1L))
        else -> null
    }

    fun result(tool: String, json: JSONObject?): ToolResult? {
        if (json == null) return null
        return when (tool) {
            "request_confirmation" -> ConfirmationResultData(
                allowed = bool(json, "allowed", false),
                title = optionalText(json, "title"),
                message = optionalText(json, "message"),
                kind = optionalText(json, "kind"),
                fields = if (has(json, "fields")) fields(json) else null,
                note = optionalText(json, "note"),
                allowLabel = optionalText(json, "allowLabel"),
            )
            "set_timer" -> TimerResultData(
                id = long(json, "id", 0L),
                kind = text(json, "kind", "timer"),
                triggerAt = long(json, "triggerAt", 0L),
                exact = bool(json, "exact", false),
                notifications = bool(json, "notifications", false),
            )
            "set_alarm" -> AlarmResultData(
                id = long(json, "id", 0L),
                kind = text(json, "kind", "alarm"),
                triggerAt = long(json, "triggerAt", 0L),
                hour = int(json, "hour", 0),
                minute = int(json, "minute", 0),
                days = intList(json, "days"),
                exact = bool(json, "exact", false),
                notifications = bool(json, "notifications", false),
            )
            "reminder_add", "reminder_update", "reminder_done" -> ReminderChangeResultData(
                id = long(json, "id", 0L),
                text = text(json, "text"),
                note = text(json, "note"),
                dueAt = long(json, "dueAt", 0L),
                at = text(json, "at"),
                kind = text(json, "kind", "task"),
                done = bool(json, "done", false),
            )
            "reminder_list" -> ReminderListResultData(reminderTasks(json))
            "list_reminders" -> RemindersResultData(reminders(json))
            "control_torch" -> TorchResultData(on = bool(json, "on", false))
            "set_volume" -> VolumeResultData(
                stream = text(json, "stream"),
                requestedPercent = int(json, "requestedPercent", -1),
                actualPercent = int(json, "actualPercent", -1),
                verified = bool(json, "verified", false),
            )
            "open_app" -> when {
                has(json, "candidates") -> AppChoicesResultData(stringList(json, "candidates"))
                bool(json, "blocked", false) -> AppBlockedResultData(
                    packageName = text(json, "package"),
                    blocked = true,
                )
                else -> AppOpenedResultData(
                    packageName = text(json, "package"),
                    label = text(json, "label"),
                )
            }
            "open_url" -> LinkResultData(url = text(json, "url"))
            "take_photo" -> CaptureResultData(awaitingCapture = optionalText(json, "awaiting_capture"))
            "screenshot" -> CaptureResultData(awaitingConsent = optionalText(json, "awaiting_consent"))
            "location" -> LocationResultData(
                available = bool(json, "available", false),
                latitude = optionalDouble(json, "latitude"),
                longitude = optionalDouble(json, "longitude"),
                accuracyMeters = optionalInt(json, "accuracyMeters"),
                provider = optionalText(json, "provider"),
                fixAgeSeconds = optionalLong(json, "fixAgeSeconds"),
                fixTime = optionalLong(json, "fixTime"),
                fresh = optionalBool(json, "fresh"),
                fromFreshRequest = optionalBool(json, "fromFreshRequest"),
                address = optionalText(json, "address"),
                addressAvailable = optionalBool(json, "addressAvailable"),
                highAccuracy = bool(json, "highAccuracy", false),
                permission = optionalBool(json, "permission"),
                precise = optionalBool(json, "precise"),
                locationEnabled = optionalBool(json, "locationEnabled"),
                providers = if (has(json, "providers")) stringList(json, "providers") else null,
            )
            "calendar_events" -> CalendarResultData(
                events = calendarEvents(json),
                count = int(json, "count", 0),
                matched = int(json, "matched", 0),
                calendars = int(json, "calendars", 0),
                timezone = text(json, "timezone"),
                windowStart = text(json, "windowStart"),
                windowEnd = text(json, "windowEnd"),
                windowStartAt = long(json, "windowStartAt", 0L),
                windowEndAt = long(json, "windowEndAt", 0L),
                truncated = bool(json, "truncated", false),
            )
            "create_event", "update_event", "delete_event", "undo_event_delete" ->
                CalendarWriteResultData(
                    id = long(json, "id", 0L),
                    title = text(json, "title"),
                    action = text(json, "action"),
                    start = text(json, "start"),
                    end = text(json, "end"),
                    startAt = long(json, "startAt", 0L),
                    endAt = long(json, "endAt", 0L),
                    allDay = bool(json, "allDay", false),
                    calendar = text(json, "calendar"),
                    calendarId = long(json, "calendarId", 0L),
                    undoUntil = optionalLong(json, "undoUntil"),
                    invitesSent = bool(json, "invitesSent", false),
                    note = text(json, "note"),
                )
            "list_notifications" -> NotificationsResultData(
                notifications = notifications(json),
                total = optionalInt(json, "total"),
            )
            "dismiss_notification" -> DismissedResultData(
                key = text(json, "key"),
                packageName = text(json, "package"),
                app = text(json, "app"),
            )
            "reply_notification" -> ReplyNotificationResultData(
                key = text(json, "key"),
                packageName = text(json, "package"),
                app = text(json, "app"),
            )
            "media_status" -> MediaStatusResultData(
                packageName = optionalText(json, "package"),
                app = optionalText(json, "app"),
                title = optionalText(json, "title"),
                artist = optionalText(json, "artist"),
                album = optionalText(json, "album"),
                playing = bool(json, "playing", false),
                controls = json.optJSONObject("controls")?.let { mediaControls(it) },
            )
            "media_control" -> MediaControlResultData(
                action = text(json, "action"),
                packageName = text(json, "package"),
                app = text(json, "app"),
                playing = bool(json, "playing", false),
            )
            "set_dnd" -> DndResultData(
                requested = text(json, "requested"),
                actual = text(json, "actual"),
                verified = bool(json, "verified", false),
            )
            "search_contacts" -> ContactsResultData(contacts(json))
            "call_contact" -> if (has(json, "candidates")) {
                RecipientsResultData(recipients(json))
            } else {
                CallResultData(
                    name = text(json, "name"),
                    number = text(json, "number"),
                )
            }
            "compose_sms" -> if (has(json, "candidates")) {
                RecipientsResultData(recipients(json))
            } else {
                ComposedSmsResultData(
                    number = text(json, "number"),
                    hasBody = bool(json, "hasBody", false),
                )
            }
            "compose_email" -> ComposedEmailResultData(
                to = text(json, "to"),
                hasSubject = bool(json, "hasSubject", false),
                hasBody = bool(json, "hasBody", false),
            )
            "open_maps" -> MapsResultData(
                query = text(json, "query"),
                navigate = if (has(json, "navigate")) bool(json, "navigate", false) else null,
                mode = optionalText(json, "mode"),
            )
            "spotify_status" -> SpotifyStatusResultData(
                configured = bool(json, "configured", false),
                authenticated = bool(json, "authenticated", false),
                activeDevice = json.optJSONObject("activeDevice")?.let { device(it) },
                track = text(json, "track"),
                artist = text(json, "artist"),
                album = text(json, "album"),
                uri = text(json, "uri"),
                playing = bool(json, "playing", false),
            )
            "spotify_search" -> SpotifySearchResultData(
                configured = optionalBool(json, "configured"),
                authenticated = optionalBool(json, "authenticated"),
                query = text(json, "query"),
                type = optionalText(json, "type"),
                count = optionalInt(json, "count"),
                results = if (has(json, "results")) hits(json) else null,
                opened = optionalBool(json, "opened"),
            )
            "spotify_play", "spotify_pause", "spotify_next", "spotify_previous" ->
                SpotifyPlaybackResultData(
                    playing = bool(json, "playing", false),
                    track = text(json, "track"),
                    artist = text(json, "artist"),
                    album = text(json, "album"),
                    uri = text(json, "uri"),
                    activeDevice = json.optJSONObject("activeDevice")?.let { device(it) },
                    action = optionalText(json, "action"),
                    requestedUri = optionalText(json, "requestedUri"),
                    requestedType = optionalText(json, "requestedType"),
                    verified = optionalBool(json, "verified"),
                )
            "spotify_open" -> SpotifyOpenResultData(
                opened = bool(json, "opened", false),
                packageName = optionalText(json, "package"),
                query = optionalText(json, "query"),
                configured = optionalBool(json, "configured"),
                authenticated = optionalBool(json, "authenticated"),
            )
            "read_sms" -> SmsResultData(
                messages = messages(json),
                conversations = conversations(json),
                matched = int(json, "matched", 0),
                total = int(json, "total", 0),
                source = text(json, "source"),
                note = optionalText(json, "note"),
                shown = optionalInt(json, "shown"),
            )
            "device_status" -> DeviceStatusResultData(
                time = text(json, "time"),
                timezone = text(json, "timezone"),
                batteryPercent = optionalInt(json, "batteryPercent"),
                charging = optionalBool(json, "charging"),
                network = json.optJSONObject("network")?.let { network(it) },
                volumes = json.optJSONObject("volumes")?.let { volumes(it) },
                ringerMode = optionalText(json, "ringerMode"),
                dndAccess = optionalBool(json, "dndAccess"),
                dnd = optionalText(json, "dnd"),
                notificationAccess = bool(json, "notificationAccess", false),
                contactsAccess = bool(json, "contactsAccess", false),
                callAccess = bool(json, "callAccess", false),
                screenOn = bool(json, "screenOn", true),
                device = text(json, "device"),
                androidVersion = text(json, "androidVersion"),
                sdkInt = int(json, "sdkInt", 0),
                appVersion = text(json, "appVersion"),
                appVersionCode = int(json, "appVersionCode", 0),
                locale = text(json, "locale"),
                actionsEnabled = bool(json, "actionsEnabled", false),
                backgroundBridge = bool(json, "backgroundBridge", false),
                reminders = int(json, "reminders", 0),
            )
            // cancel_reminder has no data; unknown tools stay possible.
            "automation_create", "automation_update", "automation_pause", "automation_delete" ->
                AutomationChangeResultData(
                    id = long(json, "id", 0L),
                    title = text(json, "title"),
                    enabled = bool(json, "enabled", false),
                    trigger = text(json, "trigger"),
                    action = text(json, "action"),
                    lastRunAt = long(json, "lastRunAt", 0L),
                    lastStatus = text(json, "lastStatus"),
                )
            "automation_list" -> AutomationListResultData(automations(json))
            AutomationHook.TOOL -> AutomationHookResultData(
                accepted = bool(json, "accepted", false),
                code = text(json, "code"),
                status = text(json, "status"),
                message = text(json, "message"),
            )
            else -> null
        }
    }

    fun encodeArgs(args: ToolArgs): JSONObject = when (args) {
        is TimerArgsData -> JSONObject()
            .put("seconds", args.seconds)
            .put("label", args.label)
        is AlarmArgsData -> JSONObject()
            .put("hour", args.hour)
            .put("minute", args.minute)
            .put("label", args.label)
            .put("days", JSONArray(args.days))
        is ReminderAddArgsData -> JSONObject()
            .put("text", args.text)
            .put("note", args.note)
            .put("kind", args.kind)
            .put("dueAt", args.dueAt)
            .putOptional("inMinutes", args.inMinutes)
            .put("days", JSONArray(args.days))
        is ReminderListArgsData -> JSONObject()
            .put("filter", args.filter)
            .putOptional("limit", args.limit)
        is ReminderUpdateArgsData -> JSONObject()
            .put("id", args.id)
            .putOptional("text", args.text)
            .putOptional("note", args.note)
            .putOptional("dueAt", args.dueAt)
            .putOptional("inMinutes", args.inMinutes)
            .putOptional("days", args.days?.let { JSONArray(it) })
            .putOptional("done", args.done)
        is ReminderDoneArgsData -> JSONObject()
            .put("id", args.id)
            .put("done", args.done)
        is TorchArgsData -> JSONObject().put("on", args.on)
        is VolumeArgsData -> JSONObject()
            .put("stream", args.stream)
            .put("percent", args.percent)
        is OpenAppArgsData -> JSONObject().put("name", args.name)
        is OpenUrlArgsData -> JSONObject().put("url", args.url)
        is LocationArgsData -> JSONObject().put("high_accuracy", args.highAccuracy)
        is CalendarArgsData -> JSONObject()
            .put("start", args.start)
            .put("end", args.end)
            .put("query", args.query)
            .putOptional("limit", args.limit)
            .put("include_declined", args.includeDeclined)
        is CalendarCreateArgsData -> JSONObject()
            .put("title", args.title)
            .put("start", args.start)
            .put("end", args.end)
            .putOptional("durationMinutes", args.durationMinutes)
            .put("location", args.location)
            .put("description", args.description)
            .put("all_day", args.allDay)
            .putOptional("calendarId", args.calendarId)
            .put("calendarName", args.calendarName)
            .put("attendees", args.attendees)
        is CalendarUpdateArgsData -> JSONObject()
            .put("id", args.id)
            .putOptional("title", args.title)
            .putOptional("start", args.start)
            .putOptional("end", args.end)
            .putOptional("durationMinutes", args.durationMinutes)
            .putOptional("location", args.location)
            .putOptional("description", args.description)
        is CalendarDeleteArgsData -> JSONObject()
            .put("id", args.id)
            .put("title", args.title)
            .put("scope", args.scope)
        is CalendarUndoArgsData -> JSONObject().put("id", args.id)
        is NoToolArgs -> JSONObject()
        is CancelReminderArgsData -> JSONObject().put("id", args.id)
        is ListNotificationsArgsData -> JSONObject().putOptional("limit", args.limit)
        is ReadSmsArgsData -> JSONObject()
            .put("contact", args.contact)
            .put("query", args.query)
            .putOptional("limit", args.limit)
        is DismissNotificationArgsData -> JSONObject().put("key", args.key)
        is ReplyNotificationArgsData -> JSONObject()
            .put("key", args.key)
            .put("text", args.text)
        is MediaControlArgsData -> JSONObject().put("action", args.action)
        is SetDndArgsData -> JSONObject().put("mode", args.mode)
        is SearchContactsArgsData -> JSONObject()
            .put("query", args.query)
            .putOptional("limit", args.limit)
        is CallContactArgsData -> JSONObject()
            .put("name", args.name)
            .put("number", args.number)
        is ComposeSmsArgsData -> JSONObject()
            .put("name", args.name)
            .put("number", args.number)
            .put("body", args.body)
        is ComposeEmailArgsData -> JSONObject()
            .put("to", args.to)
            .put("subject", args.subject)
            .put("body", args.body)
        is OpenMapsArgsData -> JSONObject()
            .put("query", args.query)
            .put("navigate", args.navigate)
            .putOptional("mode", args.mode)
        is SpotifySearchArgsData -> JSONObject()
            .put("query", args.query)
            .putOptional("type", args.type)
            .putOptional("limit", args.limit)
        is SpotifyPlayArgsData -> JSONObject()
            .put("query", args.query)
            .put("uri", args.uri)
        is SpotifyOpenArgsData -> JSONObject().put("query", args.query)
        is ConfirmationArgsData -> JSONObject()
            .put("title", args.title)
            .put("message", args.message)
            .put("kind", args.kind)
            .put("fields", JSONArray(args.fields.map { JSONObject().put("label", it.label).put("value", it.value) }))
            .put("note", args.note)
            .put("allowLabel", args.allowLabel)
        is AutomationCreateArgsData -> JSONObject()
            .put("title", args.title)
            .put("trigger", args.trigger)
            .put("at", args.at)
            .put("repeat", args.repeat)
            .putOptional("hour", args.hour)
            .putOptional("minute", args.minute)
            .put("days", JSONArray(args.days))
            .put("package", args.packageName)
            .put("text", args.text)
            .putOptional("plugged", args.plugged)
            .putOptional("battery_at_most", args.batteryAtMost)
            .put("ssid", args.ssid)
            .putOptional("connected", args.connected)
            .putOptional("latitude", args.latitude)
            .putOptional("longitude", args.longitude)
            .putOptional("radiusMeters", args.radiusMeters)
            .putOptional("enter", args.enter)
            .put("label", args.label)
            .put("action", args.action)
            .put("notification_title", args.notificationTitle)
            .put("notification_body", args.notificationBody)
            .put("prompt", args.prompt)
            .put("phone_tool", args.phoneTool)
            .putOptional("phone_args", args.phoneArgs)
            .put("enabled", args.enabled)
        is AutomationUpdateArgsData -> JSONObject()
            .put("id", args.id)
            .putOptional("title", args.title)
            .putOptional("enabled", args.enabled)
            .putOptional("trigger", args.trigger)
            .putOptional("at", args.at)
            .putOptional("repeat", args.repeat)
            .putOptional("hour", args.hour)
            .putOptional("minute", args.minute)
            .putOptional("days", args.days?.let { JSONArray(it) })
            .putOptional("package", args.packageName)
            .putOptional("text", args.text)
            .putOptional("plugged", args.plugged)
            .putOptional("battery_at_most", args.batteryAtMost)
            .putOptional("ssid", args.ssid)
            .putOptional("connected", args.connected)
            .putOptional("latitude", args.latitude)
            .putOptional("longitude", args.longitude)
            .putOptional("radiusMeters", args.radiusMeters)
            .putOptional("enter", args.enter)
            .putOptional("label", args.label)
            .putOptional("action", args.action)
            .putOptional("notification_title", args.notificationTitle)
            .putOptional("notification_body", args.notificationBody)
            .putOptional("prompt", args.prompt)
            .putOptional("phone_tool", args.phoneTool)
            .putOptional("phone_args", args.phoneArgs)
        is AutomationListArgsData -> JSONObject().putOptional("limit", args.limit)
        is AutomationPauseArgsData -> JSONObject()
            .put("id", args.id)
            .put("paused", args.paused)
        is AutomationDeleteArgsData -> JSONObject().put("id", args.id)
        is AutomationHookArgsData -> JSONObject()
            .put("id", args.id)
            .put("text", args.text)
    }

    fun encodeResult(result: ToolResult): JSONObject = when (result) {
        is ConfirmationResultData -> JSONObject()
            .put("allowed", result.allowed)
            .putOptional("title", result.title)
            .putOptional("message", result.message)
            .putOptional("kind", result.kind)
            .putOptional("fields", result.fields?.let { list ->
                JSONArray(list.map { JSONObject().put("label", it.label).put("value", it.value) })
            })
            .putOptional("note", result.note)
            .putOptional("allowLabel", result.allowLabel)
        is CaptureResultData -> JSONObject()
            .putOptional("awaiting_capture", result.awaitingCapture)
            .putOptional("awaiting_consent", result.awaitingConsent)
        is LocationResultData -> JSONObject()
            .put("available", result.available)
            .putOptional("latitude", result.latitude)
            .putOptional("longitude", result.longitude)
            .putOptional("accuracyMeters", result.accuracyMeters)
            .putOptional("provider", result.provider)
            .putOptional("fixAgeSeconds", result.fixAgeSeconds)
            .putOptional("fixTime", result.fixTime)
            .putOptional("fresh", result.fresh)
            .putOptional("fromFreshRequest", result.fromFreshRequest)
            .putOptional("address", result.address)
            .putOptional("addressAvailable", result.addressAvailable)
            .put("highAccuracy", result.highAccuracy)
            .putOptional("permission", result.permission)
            .putOptional("precise", result.precise)
            .putOptional("locationEnabled", result.locationEnabled)
            .putOptional("providers", result.providers?.let { JSONArray(it) })
        is CalendarResultData -> JSONObject()
            .put("events", JSONArray(result.events.map { event ->
                JSONObject()
                    .put("title", event.title)
                    .put("start", event.start)
                    .put("end", event.end)
                    .put("startAt", event.startAt)
                    .put("endAt", event.endAt)
                    .put("allDay", event.allDay)
                    .put("location", event.location)
                    .put("calendar", event.calendar)
                    .put("organizer", event.organizer)
                    .put("selfStatus", event.selfStatus)
                    .put("id", event.id)
            }))
            .put("count", result.count)
            .put("matched", result.matched)
            .put("calendars", result.calendars)
            .put("timezone", result.timezone)
            .put("windowStart", result.windowStart)
            .put("windowEnd", result.windowEnd)
            .put("windowStartAt", result.windowStartAt)
            .put("windowEndAt", result.windowEndAt)
            .put("truncated", result.truncated)
        is CalendarWriteResultData -> JSONObject()
            .put("id", result.id)
            .put("title", result.title)
            .put("action", result.action)
            .put("start", result.start)
            .put("end", result.end)
            .put("startAt", result.startAt)
            .put("endAt", result.endAt)
            .put("allDay", result.allDay)
            .put("calendar", result.calendar)
            .put("calendarId", result.calendarId)
            .putOptional("undoUntil", result.undoUntil)
            .put("invitesSent", result.invitesSent)
            .put("note", result.note)
        is TimerResultData -> JSONObject()
            .put("id", result.id)
            .put("kind", result.kind)
            .put("triggerAt", result.triggerAt)
            .put("exact", result.exact)
            .put("notifications", result.notifications)
        is AlarmResultData -> JSONObject()
            .put("id", result.id)
            .put("kind", result.kind)
            .put("triggerAt", result.triggerAt)
            .put("hour", result.hour)
            .put("minute", result.minute)
            .put("days", JSONArray(result.days))
            .put("exact", result.exact)
            .put("notifications", result.notifications)
        is ReminderChangeResultData -> JSONObject()
            .put("id", result.id)
            .put("text", result.text)
            .put("note", result.note)
            .put("dueAt", result.dueAt)
            .put("at", result.at)
            .put("kind", result.kind)
            .put("done", result.done)
        is ReminderListResultData -> JSONObject().put(
            "reminders",
            JSONArray(result.reminders.map { reminderTaskJson(it) }),
        )
        is RemindersResultData -> JSONObject().put(
            "reminders",
            JSONArray(result.reminders.map { reminderJson(it) }),
        )
        is TorchResultData -> JSONObject().put("on", result.on)
        is VolumeResultData -> JSONObject()
            .put("stream", result.stream)
            .put("requestedPercent", result.requestedPercent)
            .put("actualPercent", result.actualPercent)
            .put("verified", result.verified)
        is AppOpenedResultData -> JSONObject()
            .put("package", result.packageName)
            .put("label", result.label)
        is AppBlockedResultData -> JSONObject()
            .put("package", result.packageName)
            .put("blocked", result.blocked)
        is AppChoicesResultData -> JSONObject().put("candidates", JSONArray(result.candidates))
        is LinkResultData -> JSONObject().put("url", result.url)
        is NotificationsResultData -> JSONObject()
            .put("notifications", JSONArray(result.notifications.map { notificationJson(it) }))
            .putOptional("total", result.total)
        is DismissedResultData -> JSONObject()
            .put("key", result.key)
            .put("package", result.packageName)
            .put("app", result.app)
        is ReplyNotificationResultData -> JSONObject()
            .put("key", result.key)
            .put("package", result.packageName)
            .put("app", result.app)
        is MediaStatusResultData -> JSONObject()
            .put("playing", result.playing)
            .also { out ->
                result.packageName?.let { out.put("package", it) }
                result.app?.let { out.put("app", it) }
                result.title?.let { out.put("title", it) }
                result.artist?.let { out.put("artist", it) }
                result.album?.let { out.put("album", it) }
                out.put("controls", result.controls?.let { controlsJson(it) } ?: JSONObject())
            }
        is MediaControlResultData -> JSONObject()
            .put("action", result.action)
            .put("package", result.packageName)
            .put("app", result.app)
            .put("playing", result.playing)
        is DndResultData -> JSONObject()
            .put("requested", result.requested)
            .put("actual", result.actual)
            .put("verified", result.verified)
        is ContactsResultData -> JSONObject().put(
            "contacts",
            JSONArray(result.contacts.map { contact ->
                JSONObject()
                    .put("name", contact.name)
                    .put("phones", JSONArray(contact.phones))
                    .put("emails", JSONArray(contact.emails))
            }),
        )
        is CallResultData -> JSONObject()
            .put("name", result.name)
            .put("number", result.number)
        is RecipientsResultData -> JSONObject().put(
            "candidates",
            JSONArray(result.candidates.map {
                JSONObject().put("name", it.name).put("number", it.number)
            }),
        )
        is ComposedSmsResultData -> JSONObject()
            .put("number", result.number)
            .put("hasBody", result.hasBody)
        is ComposedEmailResultData -> JSONObject()
            .put("to", result.to)
            .put("hasSubject", result.hasSubject)
            .put("hasBody", result.hasBody)
        is MapsResultData -> JSONObject()
            .put("query", result.query)
            .putOptional("navigate", result.navigate)
            .putOptional("mode", result.mode)
        is SpotifyStatusResultData -> JSONObject()
            .put("configured", result.configured)
            .put("authenticated", result.authenticated)
            .put("activeDevice", result.activeDevice?.let { deviceJson(it) } ?: JSONObject.NULL)
            .put("track", result.track)
            .put("artist", result.artist)
            .put("album", result.album)
            .put("uri", result.uri)
            .put("playing", result.playing)
        is SpotifySearchResultData -> JSONObject()
            .putOptional("configured", result.configured)
            .putOptional("authenticated", result.authenticated)
            .put("query", result.query)
            .putOptional("type", result.type)
            .putOptional("count", result.count)
            .putOptional("results", result.results?.let { hits ->
                JSONArray(hits.map { hitJson(it) })
            })
            .putOptional("opened", result.opened)
        is SpotifyOpenResultData -> JSONObject()
            .put("opened", result.opened)
            .putOptional("package", result.packageName)
            .putOptional("query", result.query)
            .putOptional("configured", result.configured)
            .putOptional("authenticated", result.authenticated)
        is SpotifyPlaybackResultData -> JSONObject()
            .put("playing", result.playing)
            .put("track", result.track)
            .put("artist", result.artist)
            .put("album", result.album)
            .put("uri", result.uri)
            .put("activeDevice", result.activeDevice?.let { deviceJson(it) } ?: JSONObject.NULL)
            .putOptional("action", result.action)
            .putOptional("requestedUri", result.requestedUri)
            .putOptional("requestedType", result.requestedType)
            .putOptional("verified", result.verified)
        is SmsResultData -> JSONObject()
            .put("messages", JSONArray(result.messages.map {
                JSONObject()
                    .put("from", it.from)
                    .put("text", it.text)
                    .put("at", it.at)
                    .put("time", it.time)
            }))
            .put("conversations", JSONArray(result.conversations.map {
                JSONObject()
                    .put("from", it.from)
                    .put("lastAt", it.lastAt)
                    .put("time", it.time)
                    .put("count", it.count)
            }))
            .put("matched", result.matched)
            .put("total", result.total)
            .put("source", result.source)
            .putOptional("note", result.note)
            .putOptional("shown", result.shown)
        is DeviceStatusResultData -> JSONObject()
            .put("time", result.time)
            .put("timezone", result.timezone)
            .putOptional("batteryPercent", result.batteryPercent)
            .putOptional("charging", result.charging)
            .putOptional("network", result.network?.let {
                JSONObject().put("transport", it.transport).put("validated", it.validated)
            })
            .putOptional("volumes", result.volumes?.let {
                JSONObject()
                    .put("media", it.media)
                    .put("ring", it.ring)
                    .put("alarm", it.alarm)
                    .put("notification", it.notification)
            })
            .putOptional("ringerMode", result.ringerMode)
            .putOptional("dndAccess", result.dndAccess)
            .putOptional("dnd", result.dnd)
            .put("notificationAccess", result.notificationAccess)
            .put("contactsAccess", result.contactsAccess)
            .put("callAccess", result.callAccess)
            .put("screenOn", result.screenOn)
            .put("device", result.device)
            .put("androidVersion", result.androidVersion)
            .put("sdkInt", result.sdkInt)
            .put("appVersion", result.appVersion)
            .put("appVersionCode", result.appVersionCode)
            .put("locale", result.locale)
            .put("actionsEnabled", result.actionsEnabled)
            .put("backgroundBridge", result.backgroundBridge)
            .put("reminders", result.reminders)
        is AutomationListResultData -> JSONObject().put(
            "automations",
            JSONArray(result.automations.map { automationJson(it) }),
        )
        is AutomationChangeResultData -> automationJson(
            AutomationItemData(
                id = result.id,
                title = result.title,
                enabled = result.enabled,
                trigger = result.trigger,
                action = result.action,
                lastRunAt = result.lastRunAt,
                lastStatus = result.lastStatus,
            ),
        )
        is AutomationHookResultData -> JSONObject()
            .put("accepted", result.accepted)
            .put("code", result.code)
            .put("status", result.status)
            .put("message", result.message)
    }

    // ------------------------------------------------------------ decode helpers

    private fun has(json: JSONObject, key: String): Boolean = json.has(key) && !json.isNull(key)

    private fun text(json: JSONObject, key: String, fallback: String = ""): String =
        when (val value = json.opt(key)) {
            null -> fallback
            JSONObject.NULL -> fallback
            is String -> value
            is Number, is Boolean -> value.toString()
            else -> fallback
        }

    private fun optionalText(json: JSONObject, key: String): String? =
        if (!has(json, key)) null else text(json, key)

    private fun int(json: JSONObject, key: String, fallback: Int): Int =
        number(json.opt(key))?.toInt() ?: fallback

    private fun optionalInt(json: JSONObject, key: String): Int? =
        if (!json.has(key) || json.isNull(key)) null else int(json, key, 0)

    private fun optionalLong(json: JSONObject, key: String): Long? =
        if (!json.has(key) || json.isNull(key)) null else long(json, key, 0L)

    private fun optionalDouble(json: JSONObject, key: String): Double? =
        if (!json.has(key) || json.isNull(key)) null else number(json.opt(key))?.toDouble()

    private fun long(json: JSONObject, key: String, fallback: Long): Long =
        number(json.opt(key))?.toLong() ?: fallback

    private fun bool(json: JSONObject, key: String, fallback: Boolean): Boolean =
        when (val value = json.opt(key)) {
            null -> fallback
            JSONObject.NULL -> fallback
            is Boolean -> value
            is Number -> value.toInt() != 0
            is String -> when (value.trim().lowercase(Locale.US)) {
                "true", "1", "yes", "on" -> true
                "false", "0", "no", "off" -> false
                else -> fallback
            }
            else -> fallback
        }

    private fun optionalBool(json: JSONObject, key: String): Boolean? =
        if (!has(json, key)) null else bool(json, key, false)

    private fun number(value: Any?): Number? = when (value) {
        is Number -> value
        is String -> value.trim().toDoubleOrNull()
        is Boolean -> if (value) 1 else 0
        else -> null
    }

    private fun intList(json: JSONObject, key: String): List<Int> {
        val array = json.optJSONArray(key) ?: return emptyList()
        return (0 until array.length()).map { index -> intValue(array.opt(index), 0) }
    }

    private fun stringList(json: JSONObject, key: String): List<String> {
        val array = json.optJSONArray(key) ?: return emptyList()
        return (0 until array.length()).map { index ->
            when (val value = array.opt(index)) {
                null, JSONObject.NULL -> ""
                is String -> value
                else -> value.toString()
            }
        }
    }

    private fun intValue(value: Any?, fallback: Int): Int = number(value)?.toInt() ?: fallback

    private fun fields(json: JSONObject): List<ToolField> {
        val array = json.optJSONArray("fields") ?: return emptyList()
        return (0 until array.length()).map { index ->
            val field = array.optJSONObject(index)
            ToolField(
                label = if (field == null) "" else text(field, "label"),
                value = if (field == null) "" else text(field, "value"),
            )
        }
    }

    private fun reminders(json: JSONObject): List<ReminderItemData> {
        val array = json.optJSONArray("reminders") ?: return emptyList()
        return (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            ReminderItemData(
                id = long(item, "id", 0L),
                kind = text(item, "kind"),
                triggerAt = long(item, "triggerAt", 0L),
                at = text(item, "at"),
                label = text(item, "label"),
                days = intList(item, "days"),
            )
        }
    }

    private fun reminderTasks(json: JSONObject): List<ReminderTaskData> {
        val array = json.optJSONArray("reminders") ?: return emptyList()
        return (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            ReminderTaskData(
                id = long(item, "id", 0L),
                text = text(item, "text"),
                note = text(item, "note"),
                dueAt = long(item, "dueAt", 0L),
                at = text(item, "at"),
                kind = text(item, "kind"),
                done = bool(item, "done", false),
            )
        }
    }

    private fun calendarEvents(json: JSONObject): List<CalendarEventItemData> {
        val array = json.optJSONArray("events") ?: return emptyList()
        return (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            CalendarEventItemData(
                title = text(item, "title"),
                start = text(item, "start"),
                end = text(item, "end"),
                startAt = long(item, "startAt", 0L),
                endAt = long(item, "endAt", 0L),
                allDay = bool(item, "allDay", false),
                location = text(item, "location"),
                calendar = text(item, "calendar"),
                organizer = text(item, "organizer"),
                selfStatus = text(item, "selfStatus"),
                id = long(item, "id", 0L),
            )
        }
    }

    private fun notifications(json: JSONObject): List<NotificationItemData> {
        val array = json.optJSONArray("notifications") ?: return emptyList()
        return (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            NotificationItemData(
                key = text(item, "key"),
                packageName = text(item, "package"),
                app = text(item, "app"),
                title = text(item, "title"),
                text = text(item, "text"),
                postedAt = long(item, "postedAt", 0L),
                ongoing = bool(item, "ongoing", false),
                clearable = bool(item, "clearable", false),
            )
        }
    }

    private fun contacts(json: JSONObject): List<ContactItemData> {
        val array = json.optJSONArray("contacts") ?: return emptyList()
        return (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            ContactItemData(
                name = text(item, "name"),
                phones = stringList(item, "phones"),
                emails = stringList(item, "emails"),
            )
        }
    }

    private fun recipients(json: JSONObject): List<RecipientCandidateData> {
        val array = json.optJSONArray("candidates") ?: return emptyList()
        return (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            RecipientCandidateData(
                name = text(item, "name"),
                number = text(item, "number"),
            )
        }
    }

    private fun hits(json: JSONObject): List<SpotifyHitData> {
        val array = json.optJSONArray("results") ?: return emptyList()
        return (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            SpotifyHitData(
                type = text(item, "type"),
                name = text(item, "name"),
                artist = text(item, "artist"),
                album = text(item, "album"),
                uri = text(item, "uri"),
                id = text(item, "id"),
            )
        }
    }

    private fun messages(json: JSONObject): List<SmsMessageData> {
        val array = json.optJSONArray("messages") ?: return emptyList()
        return (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            SmsMessageData(
                from = text(item, "from"),
                text = text(item, "text"),
                at = long(item, "at", 0L),
                time = text(item, "time"),
            )
        }
    }

    private fun conversations(json: JSONObject): List<SmsConversationData> {
        val array = json.optJSONArray("conversations") ?: return emptyList()
        return (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            SmsConversationData(
                from = text(item, "from"),
                lastAt = long(item, "lastAt", 0L),
                time = text(item, "time"),
                count = int(item, "count", 0),
            )
        }
    }

    private fun mediaControls(json: JSONObject): MediaControlsData = MediaControlsData(
        play = bool(json, "play", false),
        pause = bool(json, "pause", false),
        next = bool(json, "next", false),
        previous = bool(json, "previous", false),
        stop = bool(json, "stop", false),
    )

    private fun device(json: JSONObject): SpotifyDeviceData = SpotifyDeviceData(
        id = text(json, "id"),
        name = text(json, "name"),
        type = text(json, "type"),
        volumePercent = int(json, "volumePercent", 0),
    )

    private fun network(json: JSONObject): NetworkData = NetworkData(
        transport = text(json, "transport"),
        validated = bool(json, "validated", false),
    )

    private fun automations(json: JSONObject): List<AutomationItemData> {
        val array = json.optJSONArray("automations") ?: return emptyList()
        return (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            AutomationItemData(
                id = long(item, "id", 0L),
                title = text(item, "title"),
                enabled = bool(item, "enabled", false),
                trigger = text(item, "trigger"),
                action = text(item, "action"),
                lastRunAt = long(item, "lastRunAt", 0L),
                lastStatus = text(item, "lastStatus"),
            )
        }
    }

    private fun volumes(json: JSONObject): VolumeLevelsData = VolumeLevelsData(
        media = int(json, "media", 0),
        ring = int(json, "ring", 0),
        alarm = int(json, "alarm", 0),
        notification = int(json, "notification", 0),
    )

    // ------------------------------------------------------------- encode helpers

    private fun reminderJson(item: ReminderItemData): JSONObject = JSONObject()
        .put("id", item.id)
        .put("kind", item.kind)
        .put("triggerAt", item.triggerAt)
        .put("at", item.at)
        .put("label", item.label)
        .put("days", JSONArray(item.days))

    private fun reminderTaskJson(item: ReminderTaskData): JSONObject = JSONObject()
        .put("id", item.id)
        .put("text", item.text)
        .put("note", item.note)
        .put("dueAt", item.dueAt)
        .put("at", item.at)
        .put("kind", item.kind)
        .put("done", item.done)

    private fun notificationJson(item: NotificationItemData): JSONObject = JSONObject()
        .put("key", item.key)
        .put("package", item.packageName)
        .put("app", item.app)
        .put("title", item.title)
        .put("text", item.text)
        .put("postedAt", item.postedAt)
        .put("ongoing", item.ongoing)
        .put("clearable", item.clearable)

    private fun controlsJson(controls: MediaControlsData): JSONObject = JSONObject()
        .put("play", controls.play)
        .put("pause", controls.pause)
        .put("next", controls.next)
        .put("previous", controls.previous)
        .put("stop", controls.stop)

    private fun deviceJson(device: SpotifyDeviceData): JSONObject = JSONObject()
        .put("id", device.id)
        .put("name", device.name)
        .put("type", device.type)
        .put("volumePercent", device.volumePercent)

    private fun hitJson(hit: SpotifyHitData): JSONObject = JSONObject()
        .put("type", hit.type)
        .put("name", hit.name)
        .put("artist", hit.artist)
        .put("album", hit.album)
        .put("uri", hit.uri)
        .put("id", hit.id)

    private fun automationJson(item: AutomationItemData): JSONObject = JSONObject()
        .put("id", item.id)
        .put("title", item.title)
        .put("enabled", item.enabled)
        .put("trigger", item.trigger)
        .put("action", item.action)
        .put("lastRunAt", item.lastRunAt)
        .put("lastStatus", item.lastStatus)

    private fun JSONObject.putOptional(key: String, value: Any?): JSONObject {
        if (value != null) put(key, value)
        return this
    }
}
