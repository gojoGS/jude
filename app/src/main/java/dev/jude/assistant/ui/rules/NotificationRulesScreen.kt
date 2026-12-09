package dev.jude.assistant.ui.rules

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import dev.jude.assistant.R
import dev.jude.assistant.automation.NotificationRuleMatch
import dev.jude.assistant.automation.NotificationRuleMode
import dev.jude.assistant.briefing.BriefingPolicy
import dev.jude.assistant.theme.JudeTheme as JudeThemeKind
import dev.jude.assistant.ui.components.ActionRow
import dev.jude.assistant.ui.components.ActionRowKind
import dev.jude.assistant.ui.components.InfoRow
import dev.jude.assistant.ui.components.JudeDialog
import dev.jude.assistant.ui.components.JudeScaffold
import dev.jude.assistant.ui.components.Paragraph
import dev.jude.assistant.ui.components.SectionLabel
import dev.jude.assistant.ui.components.TextFieldRow
import dev.jude.assistant.ui.theme.JudeTheme
import dev.jude.assistant.ui.theme.LocalJudeTheme

/** Stateless notification-rule list, app picker, and editor. */
@Composable
internal fun NotificationRulesScreen(
    state: NotificationRulesUiState,
    onBack: () -> Unit,
    callbacks: NotificationRulesCallbacks,
) {
    JudeScaffold(title = stringResource(R.string.notif_rules_title), onBack = onBack) {
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = dimensionResource(R.dimen.ui_screen_horizontal)),
            contentPadding = PaddingValues(bottom = dimensionResource(R.dimen.ui_screen_bottom)),
        ) {
            item { SectionLabel(stringResource(R.string.notif_rules_section)) }
            if (state.rules.isEmpty()) {
                item {
                    Paragraph(stringResource(R.string.notif_rules_empty))
                }
            } else {
                items(state.rules, key = { row -> row.index }) { row ->
                    ActionRow(
                        title = row.label,
                        subtitle = ruleSummary(row),
                        onClick = { callbacks.editRule(row.index) },
                        kind = ActionRowKind.Navigation,
                    )
                }
            }
            item {
                ActionRow(
                    title = stringResource(R.string.notif_rules_add),
                    subtitle = stringResource(R.string.notif_rules_add_summary),
                    onClick = callbacks::addRule,
                    kind = ActionRowKind.Navigation,
                )
            }
            item { SectionLabel(stringResource(R.string.notif_rules_quiet_hours_section)) }
            item { QuietHoursInfo(state = state) }
            item {
                ActionRow(
                    title = stringResource(R.string.notif_rules_edit_quiet_hours),
                    subtitle = stringResource(R.string.notif_rules_edit_quiet_hours_summary),
                    onClick = callbacks::openBriefings,
                    kind = ActionRowKind.Navigation,
                )
            }
            if (!state.notificationAccess) {
                item { Paragraph(stringResource(R.string.notif_rules_no_notification_access)) }
            }
        }
    }
    state.picker?.let { picker ->
        AppPickerDialog(picker = picker, callbacks = callbacks)
    }
    state.editor?.let { editor ->
        RuleEditorDialog(editor = editor, callbacks = callbacks)
        if (editor.modePickerOpen) {
            ModePickerDialog(callbacks = callbacks)
        }
    }
    state.pendingDelete?.let { row ->
        DeleteRuleDialog(row = row, callbacks = callbacks)
    }
}

@Composable
private fun QuietHoursInfo(state: NotificationRulesUiState) {
    if (state.quietStartMinutes == state.quietEndMinutes) {
        InfoRow(
            title = stringResource(R.string.notif_rules_quiet_hours),
            subtitle = stringResource(R.string.notif_rules_quiet_hours_off),
        )
    } else {
        InfoRow(
            title = stringResource(R.string.notif_rules_quiet_hours),
            subtitle = stringResource(
                R.string.notif_rules_quiet_hours_summary,
                clock(state.quietStartMinutes),
                clock(state.quietEndMinutes),
            ),
        )
    }
}

@Composable
private fun ruleSummary(row: NotificationRuleRow): String {
    val mode = stringResource(modeLabel(row.mode))
    val sender = if (row.senderFilter.isNotEmpty()) {
        stringResource(R.string.notif_rules_row_sender, row.senderFilter)
    } else {
        stringResource(R.string.notif_rules_row_all_senders)
    }
    val note = if (row.note.isNotBlank()) {
        stringResource(R.string.notif_rules_note_suffix, clip(row.note))
    } else {
        ""
    }
    return stringResource(R.string.notif_rules_summary_format, mode, sender, note)
}

@Composable
private fun AppPickerDialog(picker: RuleAppPicker, callbacks: NotificationRulesCallbacks) {
    val theme = LocalJudeTheme.current
    AlertDialog(
        onDismissRequest = callbacks::cancelPicker,
        title = {
            Text(
                text = stringResource(
                    if (picker.manual) {
                        R.string.notif_rules_pick_app_package
                    } else {
                        R.string.notif_rules_pick_app
                    },
                ),
                style = theme.type.title,
            )
        },
        text = {
            if (picker.manual) {
                TextFieldRow(
                    label = stringResource(R.string.notif_rules_package_label),
                    value = picker.packageInput,
                    onValueChange = callbacks::setPackageInput,
                    hint = stringResource(R.string.notif_rules_package_hint),
                )
            } else {
                Column(
                    modifier = Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    picker.choices.forEach { choice ->
                        ActionRow(
                            title = stringResource(
                                R.string.notif_rules_picker_row,
                                choice.label,
                                choice.packageName,
                            ),
                            subtitle = "",
                            onClick = { callbacks.chooseApp(choice.packageName) },
                        )
                    }
                    ActionRow(
                        title = stringResource(R.string.notif_rules_pick_app_package),
                        subtitle = "",
                        onClick = callbacks::openPackagePrompt,
                        kind = ActionRowKind.Navigation,
                    )
                }
            }
        },
        confirmButton = {
            if (picker.manual) {
                TextButton(onClick = callbacks::submitPackage) {
                    Text(stringResource(R.string.notif_rules_save), style = theme.type.ui)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = callbacks::cancelPicker) {
                Text(stringResource(R.string.notif_rules_cancel), style = theme.type.ui)
            }
        },
    )
}

@Composable
private fun RuleEditorDialog(editor: RuleEditor, callbacks: NotificationRulesCallbacks) {
    val theme = LocalJudeTheme.current
    AlertDialog(
        onDismissRequest = callbacks::closeEditor,
        title = {
            Text(
                text = stringResource(
                    if (editor.index == null) {
                        R.string.notif_rules_add_title
                    } else {
                        R.string.notif_rules_edit_title
                    },
                ),
                style = theme.type.title,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    text = stringResource(
                        R.string.notif_rules_editor_app_value,
                        editor.label,
                        editor.packageName,
                    ),
                    style = theme.type.bodyStrong,
                    modifier = Modifier.padding(
                        top = dimensionResource(R.dimen.space_12),
                        bottom = dimensionResource(R.dimen.space_4),
                    ),
                )
                Text(
                    text = stringResource(R.string.notif_rules_mode),
                    style = theme.type.bodyStrong,
                )
                ActionRow(
                    title = stringResource(
                        R.string.notif_rules_mode_row,
                        stringResource(modeLabel(editor.mode)),
                        stringResource(modeDetail(editor.mode)),
                    ),
                    subtitle = "",
                    onClick = callbacks::openModePicker,
                    kind = ActionRowKind.Navigation,
                )
                TextFieldRow(
                    label = stringResource(R.string.notif_rules_field_sender),
                    value = editor.sender,
                    onValueChange = callbacks::setEditorSender,
                    hint = stringResource(R.string.notif_rules_field_sender_hint),
                )
                TextFieldRow(
                    label = stringResource(R.string.notif_rules_field_note),
                    value = editor.note,
                    onValueChange = callbacks::setEditorNote,
                    hint = stringResource(R.string.notif_rules_field_note_hint),
                )
                editor.error?.let { error ->
                    Text(
                        text = editorErrorText(error),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = dimensionResource(R.dimen.space_8)),
                        style = theme.type.bodySmall,
                        color = theme.colors.danger,
                    )
                }
                editor.index?.let { index ->
                    TextButton(onClick = { callbacks.requestDelete(index) }) {
                        Text(
                            text = stringResource(R.string.notif_rules_delete),
                            style = theme.type.ui,
                            color = theme.colors.danger,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = callbacks::saveEditor) {
                Text(stringResource(R.string.notif_rules_save), style = theme.type.ui)
            }
        },
        dismissButton = {
            TextButton(onClick = callbacks::closeEditor) {
                Text(stringResource(R.string.notif_rules_cancel), style = theme.type.ui)
            }
        },
    )
}

@Composable
private fun ModePickerDialog(callbacks: NotificationRulesCallbacks) {
    val theme = LocalJudeTheme.current
    AlertDialog(
        onDismissRequest = callbacks::closeModePicker,
        title = { Text(stringResource(R.string.notif_rules_mode), style = theme.type.title) },
        text = {
            Column {
                NotificationRuleMode.entries.forEach { mode ->
                    ActionRow(
                        title = stringResource(
                            R.string.notif_rules_mode_row,
                            stringResource(modeLabel(mode)),
                            stringResource(modeDetail(mode)),
                        ),
                        subtitle = "",
                        onClick = { callbacks.setEditorMode(mode) },
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = callbacks::closeModePicker) {
                Text(stringResource(R.string.notif_rules_cancel), style = theme.type.ui)
            }
        },
    )
}

@Composable
private fun DeleteRuleDialog(row: NotificationRuleRow, callbacks: NotificationRulesCallbacks) {
    JudeDialog(
        title = stringResource(R.string.notif_rules_delete_title),
        text = stringResource(R.string.notif_rules_delete_message, row.label),
        confirmLabel = stringResource(R.string.notif_rules_delete),
        onConfirm = callbacks::confirmDelete,
        onDismiss = callbacks::cancelDelete,
        dismissLabel = stringResource(R.string.notif_rules_cancel),
        destructive = true,
    )
}

@Composable
private fun editorErrorText(error: RuleEditorError): String = when (error) {
    RuleEditorError.PACKAGE_REQUIRED -> stringResource(R.string.notif_rules_app_required)
    RuleEditorError.SENDER_TOO_LONG ->
        pluralStringResource(R.plurals.notif_rules_sender_too_long, MAX_RULE_SENDER, MAX_RULE_SENDER)
    RuleEditorError.NOTE_TOO_LONG ->
        pluralStringResource(R.plurals.notif_rules_note_too_long, MAX_RULE_NOTE, MAX_RULE_NOTE)
    RuleEditorError.CAP_REACHED ->
        pluralStringResource(R.plurals.notif_rules_cap, NotificationRuleMatch.MAX_RULES, NotificationRuleMatch.MAX_RULES)
    RuleEditorError.SAVE_FAILED -> stringResource(R.string.notif_rules_save_failed)
}

@Composable
private fun modeLabel(mode: NotificationRuleMode): Int = when (mode) {
    NotificationRuleMode.ALLOW -> R.string.notif_rules_mode_allow
    NotificationRuleMode.MUTE -> R.string.notif_rules_mode_mute
    NotificationRuleMode.INTERRUPT -> R.string.notif_rules_mode_interrupt
}

private fun modeDetail(mode: NotificationRuleMode): Int = when (mode) {
    NotificationRuleMode.ALLOW -> R.string.notif_rules_mode_allow_detail
    NotificationRuleMode.MUTE -> R.string.notif_rules_mode_mute_detail
    NotificationRuleMode.INTERRUPT -> R.string.notif_rules_mode_interrupt_detail
}

private fun clock(minutes: Int): String =
    BriefingPolicy.timeLabel((minutes / 60) % 24, minutes % 60)

private fun clip(value: String, limit: Int = 60): String =
    if (value.length <= limit) value else value.take(limit - 1).trimEnd() + "…"

@Preview(showBackground = true)
@Composable
internal fun NotificationRulesScreenPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    NotificationRulesScreen(
        state = NotificationRulesUiState(
            rules = listOf(previewRuleRow),
            notificationAccess = true,
        ),
        onBack = {},
        callbacks = previewRuleCallbacks,
    )
}

@Preview(showBackground = true)
@Composable
internal fun QuietHoursInfoPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    QuietHoursInfo(state = NotificationRulesUiState())
}

@Preview(showBackground = true)
@Composable
internal fun AppPickerDialogPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    AppPickerDialog(
        picker = RuleAppPicker(
            choices = listOf(
                RuleAppChoice(label = "Messages", packageName = "com.android.mms"),
                RuleAppChoice(label = "Gmail", packageName = "com.google.android.gm"),
            ),
        ),
        callbacks = previewRuleCallbacks,
    )
}

@Preview(showBackground = true)
@Composable
internal fun RuleEditorDialogPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    RuleEditorDialog(
        editor = RuleEditor(
            index = 0,
            packageName = "com.android.mms",
            label = "Messages",
            mode = NotificationRuleMode.MUTE,
            sender = "+36 30 123 4567",
            note = "Mute group chats",
        ),
        callbacks = previewRuleCallbacks,
    )
}

@Preview(showBackground = true)
@Composable
internal fun ModePickerDialogPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    ModePickerDialog(callbacks = previewRuleCallbacks)
}

@Preview(showBackground = true)
@Composable
internal fun DeleteRuleDialogPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    DeleteRuleDialog(row = previewRuleRow, callbacks = previewRuleCallbacks)
}

private val previewRuleRow = NotificationRuleRow(
    index = 0,
    label = "Messages",
    packageName = "com.android.mms",
    mode = NotificationRuleMode.MUTE,
    senderFilter = "+36 30 123 4567",
    note = "Mute group chats",
)

private val previewRuleCallbacks = object : NotificationRulesCallbacks {}
