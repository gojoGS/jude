package dev.jude.assistant.ui.automations

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import dev.jude.assistant.R
import dev.jude.assistant.actions.PhoneAction
import dev.jude.assistant.automation.AutomationRepeat
import dev.jude.assistant.automation.AutomationText
import dev.jude.assistant.automation.AutomationValidation
import dev.jude.assistant.theme.JudeTheme as JudeThemeKind
import dev.jude.assistant.ui.components.JudeDialog
import dev.jude.assistant.ui.theme.JudeTheme
import dev.jude.assistant.ui.theme.LocalJudeTheme
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** The editor's choice lists, the day list, and the two platform clock pickers. */
@Composable
internal fun PickerDialogs(
    picker: String?,
    draft: AutomationDraft,
    edit: ((AutomationDraft) -> AutomationDraft) -> Unit,
    onDismiss: () -> Unit,
) {
    when (picker) {
        "trigger" -> ChoiceDialog(
            title = stringResource(R.string.automations_pick_trigger),
            options = TriggerKind.entries.map { it to triggerKindLabel(it) },
            onSelect = { kind -> edit { it.copy(triggerKind = kind) } },
            onDismiss = onDismiss,
        )
        "action" -> ChoiceDialog(
            title = stringResource(R.string.automations_pick_action),
            options = ActionKind.entries.map { it to actionKindLabel(it) },
            onSelect = { kind -> edit { it.copy(actionKind = kind) } },
            onDismiss = onDismiss,
        )
        "repeat" -> ChoiceDialog(
            title = stringResource(R.string.automations_pick_repeat),
            options = AutomationRepeat.entries.map { it to repeatLabel(it) },
            onSelect = { repeat -> edit { it.copy(repeat = repeat) } },
            onDismiss = onDismiss,
        )
        "phone" -> ChoiceDialog(
            title = stringResource(R.string.automations_phone_tool),
            options = phoneActions().map { it.id to "${it.id} · ${it.settingsLabel}" },
            onSelect = { tool -> edit { it.copy(phoneTool = tool) } },
            onDismiss = onDismiss,
        )
        "days" -> DaysDialog(
            days = draft.days,
            onToggle = { day ->
                edit {
                    val next = if (day in it.days) it.days - day else it.days + day
                    it.copy(days = next)
                }
            },
            onDismiss = onDismiss,
        )
        else -> Unit
    }
}

@Composable
private fun <T> ChoiceDialog(
    title: String,
    options: List<Pair<T, String>>,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
) {
    val theme = LocalJudeTheme.current
    JudeDialog(
        title = title,
        confirmLabel = stringResource(R.string.close),
        onConfirm = onDismiss,
        onDismiss = onDismiss,
    ) {
        options.forEach { (value, label) ->
            Text(
                text = label,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        onSelect(value)
                        onDismiss()
                    }
                    .padding(vertical = 12.dp),
                style = theme.type.bodyStrong,
            )
        }
    }
}

@Composable
private fun DaysDialog(days: Set<Int>, onToggle: (Int) -> Unit, onDismiss: () -> Unit) {
    val theme = LocalJudeTheme.current
    val labels = stringArrayResource(R.array.automations_days)
    JudeDialog(
        title = stringResource(R.string.automations_pick_days),
        confirmLabel = stringResource(R.string.close),
        onConfirm = onDismiss,
        onDismiss = onDismiss,
    ) {
        labels.forEachIndexed { index, label ->
            val day = index + 1
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onToggle(day) }
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = label,
                    modifier = Modifier.weight(1f),
                    style = theme.type.body,
                )
                Switch(
                    checked = day in days,
                    onCheckedChange = { onToggle(day) },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = theme.components.switch.checkedThumb,
                        checkedTrackColor = theme.components.switch.checkedTrack,
                        checkedBorderColor = theme.components.switch.checkedBorder,
                        uncheckedThumbColor = theme.components.switch.uncheckedThumb,
                        uncheckedTrackColor = theme.components.switch.uncheckedTrack,
                        uncheckedBorderColor = theme.components.switch.checkedBorder,
                    ),
                )
            }
        }
    }
}

internal fun pickOnceDate(editor: EditorContext) {
    val draft = editor.draft
    val seed = if (draft.onceAt > 0L) {
        Instant.ofEpochMilli(draft.onceAt).atZone(editor.zone)
    } else {
        ZonedDateTime.now(editor.zone).plusHours(1)
    }
    DatePickerDialog(
        editor.context,
        { _, year, month, day ->
            val date = LocalDate.of(year, month + 1, day)
            val at = atOf(date, draft.hour, draft.minute, editor.zone)
            if (at <= System.currentTimeMillis()) {
                editor.actions.onChange {
                    it.copy(
                        error = AutomationEditorError.Validation(
                            editor.context.getString(R.string.automations_future_only),
                        ),
                    )
                }
            } else {
                editor.edit { it.copy(onceAt = at) }
            }
        },
        seed.year,
        seed.monthValue - 1,
        seed.dayOfMonth,
    ).show()
}

internal fun pickClock(editor: EditorContext) {
    val draft = editor.draft
    TimePickerDialog(
        editor.context,
        { _, hour, minute ->
            val date = if (draft.onceAt > 0L) {
                Instant.ofEpochMilli(draft.onceAt).atZone(editor.zone).toLocalDate()
            } else {
                LocalDate.now(editor.zone)
            }
            val at = if (draft.repeat == AutomationRepeat.ONCE) {
                atOf(date, hour, minute, editor.zone)
            } else {
                draft.onceAt
            }
            editor.edit { it.copy(hour = hour, minute = minute, onceAt = at) }
        },
        draft.hour,
        draft.minute,
        true,
    ).show()
}

private fun atOf(date: LocalDate, hour: Int, minute: Int, zone: ZoneId): Long =
    ZonedDateTime.of(date, LocalTime.of(hour, minute), zone).toInstant().toEpochMilli()

@Composable
internal fun onceLabel(editor: EditorContext): String {
    val draft = editor.draft
    if (draft.onceAt <= 0L) return stringResource(R.string.automations_editor_once_pick)
    return AutomationText.stamp(draft.onceAt, editor.now, editor.zone)
}

@Composable
internal fun daysLabel(days: Set<Int>): String {
    val labels = stringArrayResource(R.array.automations_days)
    val valid = days.filter { it in 1..7 }.sorted()
    if (valid.isEmpty()) return stringResource(R.string.automations_pick_at_least_one_day)
    return valid.joinToString(", ") { labels[it - 1] }
}

@Composable
internal fun webhookEndpoint(editor: EditorContext): String {
    val draft = editor.draft
    if (!editor.capabilities.backendConfigured) {
        return stringResource(R.string.automations_webhook_no_backend)
    }
    val id = draft.existing?.id?.toString()
        ?: stringResource(R.string.automations_webhook_id_placeholder)
    return stringResource(
        R.string.automations_webhook_endpoint,
        editor.capabilities.backendUrl,
        id,
    )
}

@Composable
internal fun phoneToolLabel(tool: String): String {
    if (tool.isBlank()) return stringResource(R.string.automations_phone_tool)
    val action = phoneActions().firstOrNull { it.id == tool }
    return if (action == null) tool else "${action.id} · ${action.settingsLabel}"
}

private fun phoneActions(): List<PhoneAction> =
    PhoneAction.entries.filter { AutomationValidation.phoneTool(it.id) != null }

@Composable
internal fun triggerKindLabel(kind: TriggerKind): String = stringResource(
    when (kind) {
        TriggerKind.TIME -> R.string.automations_trigger_time
        TriggerKind.NOTIFICATION -> R.string.automations_trigger_notification
        TriggerKind.POWER -> R.string.automations_trigger_power
        TriggerKind.WIFI -> R.string.automations_trigger_wifi
        TriggerKind.CALENDAR -> R.string.automations_trigger_calendar
        TriggerKind.MANUAL -> R.string.automations_trigger_manual
        TriggerKind.GEOFENCE -> R.string.automations_trigger_location
        TriggerKind.WEBHOOK -> R.string.automations_trigger_webhook
    },
)

@Composable
internal fun actionKindLabel(kind: ActionKind): String = stringResource(
    when (kind) {
        ActionKind.NOTIFY -> R.string.automations_action_notify
        ActionKind.PROMPT -> R.string.automations_action_prompt
        ActionKind.PHONE -> R.string.automations_action_phone
    },
)

@Composable
internal fun repeatLabel(repeat: AutomationRepeat): String = stringResource(
    when (repeat) {
        AutomationRepeat.ONCE -> R.string.automations_repeat_once
        AutomationRepeat.DAILY -> R.string.automations_repeat_daily
        AutomationRepeat.WEEKDAYS -> R.string.automations_repeat_weekdays
        AutomationRepeat.WEEKLY -> R.string.automations_repeat_weekly
    },
)

@Composable
internal fun editorErrorText(error: AutomationEditorError): String = when (error) {
    AutomationEditorError.Title -> stringResource(R.string.automations_invalid_title)
    AutomationEditorError.Number -> stringResource(R.string.automations_invalid_number)
    AutomationEditorError.Latitude -> stringResource(R.string.automations_geofence_invalid_latitude)
    AutomationEditorError.Longitude -> stringResource(R.string.automations_geofence_invalid_longitude)
    AutomationEditorError.Radius -> stringResource(R.string.automations_geofence_invalid_radius)
    is AutomationEditorError.Validation -> error.message
}

@Preview(showBackground = true)
@Composable
internal fun PickerDialogsPreview() = JudeTheme(JudeThemeKind.PAPER) {
    PickerDialogs(picker = "trigger", draft = AutomationDraft(), edit = {}, onDismiss = {})
}

@Preview(showBackground = true)
@Composable
internal fun ChoiceDialogPreview() = JudeTheme(JudeThemeKind.PAPER) {
    ChoiceDialog(
        title = "Trigger",
        options = listOf(TriggerKind.TIME to "Time of day", TriggerKind.WIFI to "Wi-Fi"),
        onSelect = {},
        onDismiss = {},
    )
}

@Preview(showBackground = true)
@Composable
internal fun DaysDialogPreview() = JudeTheme(JudeThemeKind.PAPER) {
    DaysDialog(days = setOf(1, 3, 5), onToggle = {}, onDismiss = {})
}
