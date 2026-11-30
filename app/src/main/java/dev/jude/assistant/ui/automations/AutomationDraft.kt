package dev.jude.assistant.ui.automations

import dev.jude.assistant.automation.Automation
import dev.jude.assistant.automation.AutomationAction
import dev.jude.assistant.automation.AutomationJson
import dev.jude.assistant.automation.AutomationRepeat
import dev.jude.assistant.automation.AutomationTrigger
import dev.jude.assistant.automation.AutomationValidation
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

/** The trigger kinds the editor offers, in the order the picker lists them. */
internal enum class TriggerKind {
    TIME,
    NOTIFICATION,
    POWER,
    WIFI,
    CALENDAR,
    MANUAL,
    GEOFENCE,
    WEBHOOK,
}

/** The action kinds the editor offers. */
internal enum class ActionKind { NOTIFY, PROMPT, PHONE }

/** The outcome of turning a draft into a record: one record or one error. */
internal sealed interface AutomationDraftResult {
    data class Valid(val automation: Automation) : AutomationDraftResult
    data class Invalid(val error: AutomationEditorError) : AutomationDraftResult
}

/**
 * The editor's whole form, held in the ViewModel so a rotation never loses typed values.
 *
 * Every trigger and action kind keeps its own fields; [triggerKind] and [actionKind] decide which
 * ones are read, so switching kinds back and forth within one session keeps both sets.
 */
internal data class AutomationDraft(
    val existing: Automation? = null,
    val error: AutomationEditorError? = null,
    val title: String = "",
    val enabled: Boolean = true,
    val triggerKind: TriggerKind = TriggerKind.TIME,
    val actionKind: ActionKind = ActionKind.NOTIFY,
    val repeat: AutomationRepeat = AutomationRepeat.DAILY,
    val hour: Int = 7,
    val minute: Int = 0,
    val onceAt: Long = 0L,
    val days: Set<Int> = setOf(2),
    val notificationPackage: String = "",
    val notificationText: String = "",
    val powerPlugged: Boolean = true,
    val powerThreshold: String = "",
    val wifiSsid: String = "",
    val wifiConnected: Boolean = true,
    val calendarLead: String = "10",
    val calendarText: String = "",
    val latitude: String = "",
    val longitude: String = "",
    val radius: String = "200",
    val geofenceEnter: Boolean = true,
    val geofenceLabel: String = "",
    val notifyTitle: String = "",
    val notifyBody: String = "",
    val prompt: String = "",
    val phoneTool: String = "",
    val phoneArgs: String = "",
) {

    /** A record with this draft's values, or the first reason it cannot be saved. */
    fun toRecord(id: Long, now: Long, zone: ZoneId): AutomationDraftResult {
        val cleanTitle = AutomationValidation.title(title)
            ?: return AutomationDraftResult.Invalid(AutomationEditorError.Title)
        val trigger = when (val built = buildTrigger(now, zone)) {
            is DraftValue.Ok -> built.value
            is DraftValue.Failed -> return AutomationDraftResult.Invalid(built.error)
        }
        val action = when (val built = buildAction()) {
            is DraftValue.Ok -> built.value
            is DraftValue.Failed -> return AutomationDraftResult.Invalid(built.error)
        }
        val base = existing
        val changed = base != null && (base.trigger != trigger || base.action != action)
        val record = Automation(
            id = base?.id ?: id,
            title = cleanTitle,
            enabled = enabled,
            trigger = trigger,
            action = action,
            lastRunAt = base?.lastRunAt ?: 0L,
            lastStatus = base?.lastStatus.orEmpty(),
            consecutiveFailures = if (changed || enabled) 0 else base?.consecutiveFailures ?: 0,
            createdAt = base?.createdAt ?: now,
        )
        return AutomationValidation.validate(record, now).fold(
            onSuccess = { AutomationDraftResult.Valid(it) },
            onFailure = { failure ->
                AutomationDraftResult.Invalid(
                    AutomationEditorError.Validation(failure.message.orEmpty()),
                )
            },
        )
    }

    private fun buildTrigger(now: Long, zone: ZoneId): DraftValue<AutomationTrigger> =
        when (triggerKind) {
            TriggerKind.TIME -> validate(
                AutomationValidation.trigger(
                    kind = AutomationJson.KIND_TIME,
                    at = onceAtValue(zone),
                    repeat = repeat.name.lowercase(Locale.US),
                    hour = hour,
                    minute = minute,
                    days = days.toList(),
                    now = now,
                    zone = zone,
                ),
            )
            TriggerKind.NOTIFICATION -> validate(
                AutomationValidation.trigger(
                    kind = AutomationJson.KIND_NOTIFICATION,
                    packageName = notificationPackage,
                    text = notificationText,
                    now = now,
                    zone = zone,
                ),
            )
            TriggerKind.POWER -> {
                val percent = powerThreshold.trim().takeIf { it.isNotEmpty() }?.toIntOrNull()
                if (powerThreshold.isNotBlank() && percent == null) {
                    DraftValue.Failed(AutomationEditorError.Number)
                } else {
                    validate(
                        AutomationValidation.trigger(
                            kind = AutomationJson.KIND_POWER,
                            plugged = powerPlugged,
                            percentAtMost = percent,
                            now = now,
                            zone = zone,
                        ),
                    )
                }
            }
            TriggerKind.WIFI -> validate(
                AutomationValidation.trigger(
                    kind = AutomationJson.KIND_WIFI,
                    ssid = wifiSsid,
                    connected = wifiConnected,
                    now = now,
                    zone = zone,
                ),
            )
            TriggerKind.CALENDAR -> validate(
                AutomationValidation.trigger(
                    kind = AutomationJson.KIND_CALENDAR,
                    leadMinutes = calendarLead.trim().toIntOrNull() ?: 0,
                    text = calendarText,
                    now = now,
                    zone = zone,
                ),
            )
            TriggerKind.MANUAL -> DraftValue.Ok(AutomationTrigger.Manual)
            TriggerKind.GEOFENCE -> buildGeofence(now, zone)
            TriggerKind.WEBHOOK -> DraftValue.Ok(AutomationTrigger.Webhook)
        }

    private fun buildGeofence(now: Long, zone: ZoneId): DraftValue<AutomationTrigger> {
        val lat = latitude.trim().toDoubleOrNull()
            ?: return DraftValue.Failed(AutomationEditorError.Latitude)
        val lon = longitude.trim().toDoubleOrNull()
            ?: return DraftValue.Failed(AutomationEditorError.Longitude)
        val rawRadius = radius.trim()
        val meters = rawRadius.takeIf { it.isNotEmpty() }?.toIntOrNull()
        if (rawRadius.isNotEmpty() && meters == null) {
            return DraftValue.Failed(AutomationEditorError.Radius)
        }
        return validate(
            AutomationValidation.trigger(
                kind = AutomationJson.KIND_GEOFENCE,
                latitude = lat,
                longitude = lon,
                radiusMeters = meters,
                enter = geofenceEnter,
                label = geofenceLabel,
                now = now,
                zone = zone,
            ),
        )
    }

    private fun buildAction(): DraftValue<AutomationAction> = when (actionKind) {
        ActionKind.NOTIFY -> validate(
            AutomationValidation.action(
                kind = AutomationJson.ACTION_NOTIFY,
                title = notifyTitle,
                body = notifyBody,
            ),
        )
        ActionKind.PROMPT -> validate(
            AutomationValidation.action(kind = AutomationJson.ACTION_PROMPT, prompt = prompt),
        )
        ActionKind.PHONE -> validate(
            AutomationValidation.action(
                kind = AutomationJson.ACTION_PHONE,
                phoneTool = phoneTool,
                phoneArgs = phoneArgs,
            ),
        )
    }

    private fun onceAtValue(zone: ZoneId): String {
        if (onceAt <= 0L) return ""
        return Instant.ofEpochMilli(onceAt).atZone(zone).toOffsetDateTime().toString()
    }

    private fun <T> validate(result: Result<T>): DraftValue<T> = result.fold(
        onSuccess = { DraftValue.Ok(it) },
        onFailure = { DraftValue.Failed(AutomationEditorError.Validation(it.message.orEmpty())) },
    )

    private sealed interface DraftValue<out T> {
        data class Ok<T>(val value: T) : DraftValue<T>
        data class Failed(val error: AutomationEditorError) : DraftValue<Nothing>
    }

    companion object {

        /** Seeds the form from an existing row, or the new-automation defaults the old editor used. */
        fun from(automation: Automation?): AutomationDraft {
            if (automation == null) return AutomationDraft()
            val trigger = automation.trigger
            val action = automation.action
            return AutomationDraft(
                existing = automation,
                title = automation.title,
                enabled = automation.enabled,
                triggerKind = triggerKindOf(trigger),
                actionKind = actionKindOf(action),
                repeat = (trigger as? AutomationTrigger.Time)?.repeat ?: AutomationRepeat.DAILY,
                hour = (trigger as? AutomationTrigger.Time)?.hour ?: 7,
                minute = (trigger as? AutomationTrigger.Time)?.minute ?: 0,
                onceAt = (trigger as? AutomationTrigger.Time)
                    ?.takeIf { it.repeat == AutomationRepeat.ONCE }
                    ?.at
                    ?: 0L,
                days = (trigger as? AutomationTrigger.Time)
                    ?.days
                    ?.filter { it in 1..7 }
                    ?.toSet()
                    ?.ifEmpty { setOf(2) }
                    ?: setOf(2),
                notificationPackage = (trigger as? AutomationTrigger.NotificationMatch)
                    ?.packageName
                    .orEmpty(),
                notificationText = (trigger as? AutomationTrigger.NotificationMatch)?.text.orEmpty(),
                powerPlugged = (trigger as? AutomationTrigger.Power)?.plugged ?: true,
                powerThreshold = (trigger as? AutomationTrigger.Power)
                    ?.percentAtMost
                    ?.takeIf { it > 0 }
                    ?.toString()
                    .orEmpty(),
                wifiSsid = (trigger as? AutomationTrigger.Wifi)?.ssid.orEmpty(),
                wifiConnected = (trigger as? AutomationTrigger.Wifi)?.connected ?: true,
                calendarLead = (trigger as? AutomationTrigger.CalendarEvent)
                    ?.leadMinutes
                    ?.toString()
                    ?: AutomationValidation.DEFAULT_LEAD_MINUTES.toString(),
                calendarText = (trigger as? AutomationTrigger.CalendarEvent)?.text.orEmpty(),
                latitude = (trigger as? AutomationTrigger.Geofence)?.latitude?.toString().orEmpty(),
                longitude = (trigger as? AutomationTrigger.Geofence)?.longitude?.toString().orEmpty(),
                radius = (trigger as? AutomationTrigger.Geofence)
                    ?.radiusMeters
                    ?.toString()
                    ?: AutomationValidation.DEFAULT_RADIUS_METERS.toString(),
                geofenceEnter = (trigger as? AutomationTrigger.Geofence)?.enter ?: true,
                geofenceLabel = (trigger as? AutomationTrigger.Geofence)?.label.orEmpty(),
                notifyTitle = (action as? AutomationAction.Notify)?.title.orEmpty(),
                notifyBody = (action as? AutomationAction.Notify)?.body.orEmpty(),
                prompt = (action as? AutomationAction.Prompt)?.prompt.orEmpty(),
                phoneTool = (action as? AutomationAction.Phone)?.tool.orEmpty(),
                phoneArgs = (action as? AutomationAction.Phone)?.argsJson.orEmpty(),
            )
        }

        private fun triggerKindOf(trigger: AutomationTrigger): TriggerKind = when (trigger) {
            is AutomationTrigger.Time -> TriggerKind.TIME
            is AutomationTrigger.NotificationMatch -> TriggerKind.NOTIFICATION
            is AutomationTrigger.Power -> TriggerKind.POWER
            is AutomationTrigger.Wifi -> TriggerKind.WIFI
            is AutomationTrigger.CalendarEvent -> TriggerKind.CALENDAR
            is AutomationTrigger.Geofence -> TriggerKind.GEOFENCE
            AutomationTrigger.Manual -> TriggerKind.MANUAL
            AutomationTrigger.Webhook -> TriggerKind.WEBHOOK
        }

        private fun actionKindOf(action: AutomationAction): ActionKind = when (action) {
            is AutomationAction.Notify -> ActionKind.NOTIFY
            is AutomationAction.Prompt -> ActionKind.PROMPT
            is AutomationAction.Phone -> ActionKind.PHONE
        }
    }
}
