package dev.jude.assistant.ui.automations

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import dev.jude.assistant.R
import dev.jude.assistant.automation.Automation
import dev.jude.assistant.automation.AutomationRepeat
import dev.jude.assistant.automation.AutomationText
import dev.jude.assistant.theme.JudeTheme as JudeThemeKind
import dev.jude.assistant.ui.components.ActionButton
import dev.jude.assistant.ui.components.ActionEmphasis
import dev.jude.assistant.ui.components.ActionRow
import dev.jude.assistant.ui.components.ActionRowKind
import dev.jude.assistant.ui.components.JudeDialog
import dev.jude.assistant.ui.components.JudeScaffold
import dev.jude.assistant.ui.components.Paragraph
import dev.jude.assistant.ui.components.SectionLabel
import dev.jude.assistant.ui.components.SwitchRow
import dev.jude.assistant.ui.components.TextFieldRow
import dev.jude.assistant.ui.theme.JudeTheme
import dev.jude.assistant.ui.theme.LocalJudeTheme
import java.time.ZoneId

/** The editor's whole surface; the draft it draws lives in the ViewModel. */
@Composable
internal fun AutomationEditorScreen(
    draft: AutomationDraft,
    capabilities: AutomationsCapabilities,
    notice: AutomationsNotice?,
    actions: AutomationEditorActions,
) {
    val theme = LocalJudeTheme.current
    val context = LocalContext.current
    val zone = remember { ZoneId.systemDefault() }
    val now = remember { System.currentTimeMillis() }
    var picker by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    val edit: ((AutomationDraft) -> AutomationDraft) -> Unit = { transform ->
        actions.onChange { transform(it).copy(error = null) }
    }
    val editor = EditorContext(
        draft = draft,
        capabilities = capabilities,
        actions = actions,
        edit = edit,
        context = context,
        zone = zone,
        now = now,
        openPicker = { picker = it },
    )

    JudeScaffold(
        title = stringResource(
            if (draft.existing == null) R.string.automations_editor_new else R.string.automations_editor_edit,
        ),
        onBack = actions.onCancel,
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .testTag("automation_editor")
                .padding(horizontal = dimensionResource(R.dimen.ui_screen_horizontal)),
            contentPadding = PaddingValues(
                bottom = dimensionResource(R.dimen.ui_screen_bottom),
            ),
        ) {
            item("status") {
                draft.error?.let { error ->
                    Text(
                        text = editorErrorText(error),
                        modifier = Modifier.padding(top = 8.dp),
                        style = theme.type.bodySmall,
                        color = theme.colors.danger,
                    )
                }
                notice?.let { Paragraph(automationsNoticeText(it)) }
            }
            item("name") {
                TextFieldRow(
                    label = stringResource(R.string.automations_field_name),
                    value = draft.title,
                    onValueChange = { value -> edit { it.copy(title = value) } },
                    hint = stringResource(R.string.automations_field_name_hint),
                )
            }
            item("trigger-label") { SectionLabel(stringResource(R.string.automations_editor_trigger)) }
            item("trigger-picker") {
                ActionRow(
                    title = stringResource(R.string.automations_pick_trigger),
                    subtitle = triggerKindLabel(draft.triggerKind),
                    onClick = { picker = "trigger" },
                    kind = ActionRowKind.Navigation,
                )
            }
            triggerSection(editor)
            item("action-label") { SectionLabel(stringResource(R.string.automations_editor_action)) }
            item("action-picker") {
                ActionRow(
                    title = stringResource(R.string.automations_pick_action),
                    subtitle = actionKindLabel(draft.actionKind),
                    onClick = { picker = "action" },
                    kind = ActionRowKind.Navigation,
                )
            }
            actionSection(editor)
            item("enabled") {
                SwitchRow(
                    title = stringResource(R.string.automations_row_enabled),
                    subtitle = "",
                    checked = draft.enabled,
                    onCheckedChange = { value -> edit { it.copy(enabled = value) } },
                )
            }
            if (draft.existing != null) {
                item("run-now") {
                    ActionButton(
                        label = stringResource(R.string.automations_run_now),
                        onClick = actions.onRunNow,
                        emphasis = ActionEmphasis.Primary,
                    )
                }
            }
            item("buttons") { EditorButtons(draft, actions) { confirmDelete = true } }
        }
    }

    if (confirmDelete) {
        JudeDialog(
            title = stringResource(R.string.automations_delete_title),
            text = stringResource(R.string.automations_delete_message, draft.title),
            confirmLabel = stringResource(R.string.automations_delete),
            onConfirm = {
                confirmDelete = false
                actions.onDelete()
            },
            onDismiss = { confirmDelete = false },
            dismissLabel = stringResource(R.string.automations_cancel),
            destructive = true,
        )
    }
    PickerDialogs(
        picker = picker,
        draft = draft,
        edit = edit,
        onDismiss = { picker = null },
    )
}

internal data class EditorContext(
    val draft: AutomationDraft,
    val capabilities: AutomationsCapabilities,
    val actions: AutomationEditorActions,
    val edit: ((AutomationDraft) -> AutomationDraft) -> Unit,
    val context: Context,
    val zone: ZoneId,
    val now: Long,
    val openPicker: (String) -> Unit,
)

private fun LazyListScope.triggerSection(editor: EditorContext) {
    when (editor.draft.triggerKind) {
        TriggerKind.TIME -> timeSection(editor)
        TriggerKind.NOTIFICATION -> notificationSection(editor)
        TriggerKind.POWER -> powerSection(editor)
        TriggerKind.WIFI -> wifiSection(editor)
        TriggerKind.CALENDAR -> calendarSection(editor)
        TriggerKind.MANUAL -> item("manual") {
            Paragraph(stringResource(R.string.automations_editor_manual_hint))
        }
        TriggerKind.GEOFENCE -> geofenceSection(editor)
        TriggerKind.WEBHOOK -> webhookSection(editor)
    }
}

private fun LazyListScope.timeSection(editor: EditorContext) {
    val draft = editor.draft
    item("repeat") {
        ActionRow(
            title = stringResource(R.string.automations_editor_repeat),
            subtitle = repeatLabel(draft.repeat),
            onClick = { editor.openPicker("repeat") },
            kind = ActionRowKind.Navigation,
        )
    }
    timeItems(editor)
    if (draft.repeat == AutomationRepeat.WEEKLY) {
        item("days") {
            ActionRow(
                title = stringResource(R.string.automations_editor_days),
                subtitle = daysLabel(draft.days),
                onClick = { editor.openPicker("days") },
                kind = ActionRowKind.Navigation,
            )
        }
    }
}

private fun LazyListScope.notificationSection(editor: EditorContext) {
    val draft = editor.draft
    item("notification-package") {
        TextFieldRow(
            label = stringResource(R.string.automations_notification_package),
            value = draft.notificationPackage,
            onValueChange = { value -> editor.edit { it.copy(notificationPackage = value) } },
            hint = stringResource(R.string.automations_notification_package_hint),
        )
    }
    item("notification-text") {
        TextFieldRow(
            label = stringResource(R.string.automations_notification_text),
            value = draft.notificationText,
            onValueChange = { value -> editor.edit { it.copy(notificationText = value) } },
            hint = "",
        )
    }
}

private fun LazyListScope.powerSection(editor: EditorContext) {
    val draft = editor.draft
    item("power-plugged") {
        SwitchRow(
            title = stringResource(R.string.automations_power_plugged),
            subtitle = "",
            checked = draft.powerPlugged,
            onCheckedChange = { value -> editor.edit { it.copy(powerPlugged = value) } },
        )
    }
    item("power-threshold") {
        TextFieldRow(
            label = stringResource(R.string.automations_power_threshold),
            value = draft.powerThreshold,
            onValueChange = { value -> editor.edit { it.copy(powerThreshold = value) } },
            hint = stringResource(R.string.automations_power_threshold_hint),
            keyboardType = KeyboardType.Number,
        )
    }
}

private fun LazyListScope.wifiSection(editor: EditorContext) {
    val draft = editor.draft
    item("wifi-ssid") {
        TextFieldRow(
            label = stringResource(R.string.automations_wifi_ssid),
            value = draft.wifiSsid,
            onValueChange = { value -> editor.edit { it.copy(wifiSsid = value) } },
            hint = "",
        )
    }
    item("wifi-connected") {
        SwitchRow(
            title = stringResource(R.string.automations_wifi_connected),
            subtitle = "",
            checked = draft.wifiConnected,
            onCheckedChange = { value -> editor.edit { it.copy(wifiConnected = value) } },
        )
    }
}

private fun LazyListScope.calendarSection(editor: EditorContext) {
    val draft = editor.draft
    item("calendar-lead") {
        TextFieldRow(
            label = stringResource(R.string.automations_calendar_lead),
            value = draft.calendarLead,
            onValueChange = { value -> editor.edit { it.copy(calendarLead = value) } },
            hint = stringResource(R.string.automations_calendar_lead_hint),
            keyboardType = KeyboardType.Number,
        )
    }
    item("calendar-text") {
        TextFieldRow(
            label = stringResource(R.string.automations_calendar_text),
            value = draft.calendarText,
            onValueChange = { value -> editor.edit { it.copy(calendarText = value) } },
            hint = "",
        )
    }
    if (!editor.capabilities.calendarGranted) {
        item("calendar-permission") {
            Paragraph(stringResource(R.string.automations_calendar_permission))
        }
    }
}

private fun LazyListScope.geofenceSection(editor: EditorContext) {
    val draft = editor.draft
    item("latitude") {
        TextFieldRow(
            label = stringResource(R.string.automations_geofence_latitude),
            value = draft.latitude,
            onValueChange = { value -> editor.edit { it.copy(latitude = value) } },
            hint = stringResource(R.string.automations_geofence_latitude_hint),
            keyboardType = KeyboardType.Decimal,
        )
    }
    item("longitude") {
        TextFieldRow(
            label = stringResource(R.string.automations_geofence_longitude),
            value = draft.longitude,
            onValueChange = { value -> editor.edit { it.copy(longitude = value) } },
            hint = stringResource(R.string.automations_geofence_longitude_hint),
            keyboardType = KeyboardType.Decimal,
        )
    }
    item("radius") {
        TextFieldRow(
            label = stringResource(R.string.automations_geofence_radius),
            value = draft.radius,
            onValueChange = { value -> editor.edit { it.copy(radius = value) } },
            hint = stringResource(R.string.automations_geofence_radius_hint),
            keyboardType = KeyboardType.Number,
        )
    }
    item("enter") {
        SwitchRow(
            title = stringResource(R.string.automations_geofence_enter),
            subtitle = "",
            checked = draft.geofenceEnter,
            onCheckedChange = { value -> editor.edit { it.copy(geofenceEnter = value) } },
        )
    }
    item("place") {
        TextFieldRow(
            label = stringResource(R.string.automations_geofence_label),
            value = draft.geofenceLabel,
            onValueChange = { value -> editor.edit { it.copy(geofenceLabel = value) } },
            hint = stringResource(R.string.automations_geofence_label_hint),
        )
    }
    locationItems(editor)
}

private fun LazyListScope.webhookSection(editor: EditorContext) {
    item("webhook-hint") { Paragraph(stringResource(R.string.automations_webhook_hint)) }
    item("webhook-endpoint") { Paragraph(webhookEndpoint(editor)) }
    if (editor.draft.existing == null) {
        item("webhook-id") { Paragraph(stringResource(R.string.automations_webhook_id_hint)) }
    }
}


private fun LazyListScope.timeItems(editor: EditorContext) {
    val draft = editor.draft
    if (draft.repeat == AutomationRepeat.ONCE) {
        item("date") {
            ActionRow(
                title = stringResource(R.string.automations_editor_date),
                subtitle = onceLabel(editor),
                onClick = { pickOnceDate(editor) },
                kind = ActionRowKind.Navigation,
            )
        }
    }
    item("time") {
        ActionRow(
            title = stringResource(R.string.automations_editor_time),
            subtitle = AutomationText.clock(draft.hour, draft.minute),
            onClick = { pickClock(editor) },
            kind = ActionRowKind.Navigation,
        )
    }
}

private fun LazyListScope.locationItems(editor: EditorContext) {
    when {
        !editor.capabilities.fineLocationGranted -> {
            item("location-permission") {
                Paragraph(stringResource(R.string.automations_geofence_permission))
            }
            item("location-allow") {
                ActionButton(
                    label = stringResource(R.string.automations_geofence_allow),
                    onClick = editor.actions.onRequestLocation,
                )
            }
        }
        !editor.capabilities.backgroundLocationGranted -> item("location-background") {
            Paragraph(stringResource(R.string.automations_geofence_background))
        }
    }
}

private fun LazyListScope.actionSection(editor: EditorContext) {
    val draft = editor.draft
    when (draft.actionKind) {
        ActionKind.NOTIFY -> {
            item("notify-title") {
                TextFieldRow(
                    label = stringResource(R.string.automations_notification_title),
                    value = draft.notifyTitle,
                    onValueChange = { value -> editor.edit { it.copy(notifyTitle = value) } },
                    hint = "",
                )
            }
            item("notify-body") {
                EditorTextField(
                    label = stringResource(R.string.automations_notification_body),
                    value = draft.notifyBody,
                    onValueChange = { value -> editor.edit { it.copy(notifyBody = value) } },
                    hint = "",
                    multiline = true,
                )
            }
        }
        ActionKind.PROMPT -> item("prompt") {
            EditorTextField(
                label = stringResource(R.string.automations_prompt),
                value = draft.prompt,
                onValueChange = { value -> editor.edit { it.copy(prompt = value) } },
                hint = stringResource(R.string.automations_prompt_hint),
                multiline = true,
            )
        }
        ActionKind.PHONE -> {
            item("phone-tool") {
                ActionRow(
                    title = stringResource(R.string.automations_phone_tool),
                    subtitle = phoneToolLabel(draft.phoneTool),
                    onClick = { editor.openPicker("phone") },
                    kind = ActionRowKind.Navigation,
                )
            }
            item("phone-args") {
                EditorTextField(
                    label = stringResource(R.string.automations_phone_args),
                    value = draft.phoneArgs,
                    onValueChange = { value -> editor.edit { it.copy(phoneArgs = value) } },
                    hint = stringResource(R.string.automations_phone_args_hint),
                    multiline = true,
                )
            }
        }
    }
}

@Composable
private fun EditorButtons(
    draft: AutomationDraft,
    actions: AutomationEditorActions,
    onConfirmDelete: () -> Unit,
) {
    val theme = LocalJudeTheme.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = dimensionResource(R.dimen.ui_row_vertical)),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (draft.existing != null) {
            TextButton(
                onClick = onConfirmDelete,
                colors = ButtonDefaults.textButtonColors(contentColor = theme.colors.danger),
            ) {
                Text(stringResource(R.string.automations_delete), style = theme.type.ui)
            }
        }
        Spacer(Modifier.weight(1f))
        TextButton(onClick = actions.onCancel) {
            Text(
                text = stringResource(R.string.automations_cancel),
                style = theme.type.ui,
                color = theme.colors.textSecondary,
            )
        }
        TextButton(onClick = actions.onSave) {
            Text(
                text = stringResource(R.string.automations_save),
                style = theme.type.ui,
                color = theme.colors.link,
            )
        }
    }
}

@Composable
private fun EditorTextField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    hint: String,
    multiline: Boolean = false,
    keyboardType: KeyboardType = KeyboardType.Text,
) {
    val theme = LocalJudeTheme.current
    ColumnField(label) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth(),
            textStyle = theme.type.body.copy(color = theme.colors.textPrimary),
            placeholder = {
                Text(text = hint, style = theme.type.body, color = theme.colors.textMuted)
            },
            singleLine = !multiline,
            minLines = if (multiline) 3 else 1,
            shape = theme.shapes.input,
            keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = theme.colors.textPrimary,
                unfocusedTextColor = theme.colors.textPrimary,
                focusedContainerColor = theme.colors.surfaceHigh,
                unfocusedContainerColor = theme.colors.surfaceHigh,
                focusedBorderColor = theme.colors.accent,
                unfocusedBorderColor = theme.colors.stroke,
                cursorColor = theme.colors.accent,
                focusedPlaceholderColor = theme.colors.textMuted,
                unfocusedPlaceholderColor = theme.colors.textMuted,
            ),
        )
    }
}

@Composable
private fun ColumnField(label: String, content: @Composable () -> Unit) {
    val theme = LocalJudeTheme.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = dimensionResource(R.dimen.ui_row_vertical)),
    ) {
        Text(text = label, style = theme.type.bodyStrong)
        Spacer(Modifier.height(dimensionResource(R.dimen.ui_field_gap)))
        content()
    }
}

@Preview(showBackground = true)
@Composable
internal fun AutomationEditorScreenPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    AutomationEditorScreen(
        draft = AutomationDraft(title = "Morning coffee", notifyTitle = "Coffee", notifyBody = "Brewing now."),
        capabilities = AutomationsCapabilities(),
        notice = null,
        actions = AutomationEditorActions({ it }, {}, {}, {}, {}, {}),
    )
}

@Preview(showBackground = true)
@Composable
internal fun EditorButtonsPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    EditorButtons(
        draft = AutomationDraft(existing = Automation(id = 1L, title = "Morning coffee")),
        actions = AutomationEditorActions({ it }, {}, {}, {}, {}, {}),
        onConfirmDelete = {},
    )
}

@Preview(showBackground = true)
@Composable
internal fun EditorTextFieldPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    EditorTextField("Name", "Morning coffee", {}, "Required")
}

@Preview(showBackground = true)
@Composable
internal fun ColumnFieldPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    ColumnField("Name") { Text("Content") }
}
