package dev.jude.assistant.ui.briefings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import dev.jude.assistant.R
import dev.jude.assistant.briefing.BriefingPolicy
import dev.jude.assistant.theme.JudeTheme as JudeThemeKind
import dev.jude.assistant.ui.components.ActionRow
import dev.jude.assistant.ui.components.ActionRowKind
import dev.jude.assistant.ui.components.InfoRow
import dev.jude.assistant.ui.components.JudeDialog
import dev.jude.assistant.ui.components.JudeScaffold
import dev.jude.assistant.ui.components.Paragraph
import dev.jude.assistant.ui.components.SectionLabel
import dev.jude.assistant.ui.components.SwitchRow
import dev.jude.assistant.ui.components.TextFieldRow
import dev.jude.assistant.ui.theme.JudeTheme
import dev.jude.assistant.ui.theme.LocalJudeTheme
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Stateless briefing list and editor, so every state renders in a JVM test. */
@Composable
internal fun BriefingsScreen(
    state: BriefingsUiState,
    onBack: () -> Unit,
    callbacks: BriefingsCallbacks,
) {
    JudeScaffold(title = stringResource(R.string.briefings_title), onBack = onBack) {
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = dimensionResource(R.dimen.ui_screen_horizontal)),
            contentPadding = PaddingValues(bottom = dimensionResource(R.dimen.ui_screen_bottom)),
        ) {
            item { DeliverySection(state = state, callbacks = callbacks) }
            item { SectionLabel(stringResource(R.string.briefing_section_scheduled)) }
            if (state.briefings.isEmpty()) {
                item {
                    Paragraph(stringResource(R.string.briefing_empty))
                }
            } else {
                items(state.briefings, key = { row -> row.id }) { row ->
                    ActionRow(
                        title = row.name,
                        subtitle = briefingSummary(row),
                        onClick = { callbacks.editBriefing(row.id) },
                        kind = ActionRowKind.Navigation,
                    )
                }
            }
            item {
                ActionRow(
                    title = stringResource(R.string.briefing_add_title),
                    subtitle = stringResource(
                        if (state.briefings.isEmpty()) {
                            R.string.briefing_add_summary_empty
                        } else {
                            R.string.briefing_add_summary_more
                        },
                    ),
                    onClick = callbacks::addBriefing,
                    kind = ActionRowKind.Navigation,
                )
            }
        }
    }
    state.editor?.let { editor ->
        BriefingEditorDialog(editor = editor, callbacks = callbacks)
        editor.daysDraft?.let { draft ->
            DaysDialog(draft = draft, callbacks = callbacks)
        }
    }
    state.pendingDelete?.let { row ->
        DeleteBriefingDialog(row = row, callbacks = callbacks)
    }
}

@Composable
private fun DeliverySection(state: BriefingsUiState, callbacks: BriefingsCallbacks) {
    SectionLabel(stringResource(R.string.briefing_section_delivery))
    SwitchRow(
        title = stringResource(R.string.briefing_master_title),
        subtitle = stringResource(R.string.briefing_master_subtitle),
        checked = state.enabled,
        onCheckedChange = callbacks::setMasterEnabled,
    )
    ActionRow(
        title = stringResource(R.string.briefing_quiet_start_title),
        subtitle = stringResource(
            R.string.briefing_quiet_start_subtitle,
            BriefingPolicy.timeLabel(state.quietStartMinutes / 60, state.quietStartMinutes % 60),
        ),
        onClick = callbacks::pickQuietStart,
        kind = ActionRowKind.Navigation,
    )
    ActionRow(
        title = stringResource(R.string.briefing_quiet_end_title),
        subtitle = stringResource(
            R.string.briefing_quiet_end_subtitle,
            BriefingPolicy.timeLabel(state.quietEndMinutes / 60, state.quietEndMinutes % 60),
        ),
        onClick = callbacks::pickQuietEnd,
        kind = ActionRowKind.Navigation,
    )
    if (!state.notificationsEnabled) {
        InfoRow(
            title = stringResource(R.string.briefing_notifications_off_title),
            subtitle = stringResource(R.string.briefing_notifications_off_body),
        )
    }
    if (!state.exactAlarmsAllowed) {
        InfoRow(
            title = stringResource(R.string.briefing_exact_alarms_off_title),
            subtitle = stringResource(R.string.briefing_exact_alarms_off_body),
        )
    }
}

@Composable
private fun briefingSummary(row: BriefingRow): String {
    val state = stringResource(
        if (row.enabled) R.string.briefing_state_on else R.string.briefing_state_off,
    )
    val stateWithInterrupt = if (row.interrupt) {
        state + stringResource(R.string.briefing_interrupt_suffix)
    } else {
        state
    }
    return stringResource(
        R.string.briefing_row_summary,
        row.timeLabel,
        row.daysLabel,
        stateWithInterrupt,
        lastRunText(row.lastRun),
    )
}

@Composable
private fun lastRunText(run: BriefingRunView?): String {
    if (run == null) return stringResource(R.string.briefing_last_run_never)
    val stamp = remember(run.at) { stamp(run.at) }
    val base = stringResource(
        when (run.outcome) {
            BriefingRunOutcome.DELIVERED -> R.string.briefing_last_run_delivered
            BriefingRunOutcome.FAILED -> R.string.briefing_last_run_failed
            BriefingRunOutcome.SKIPPED -> R.string.briefing_last_run_skipped
        },
        stamp,
    )
    return if (run.detail.isBlank()) {
        base
    } else {
        stringResource(R.string.briefing_last_run_detail, base, run.detail)
    }
}

/** Today shows a clock time; an older run shows its date, matching the activity's status line. */
private fun stamp(at: Long): String {
    val now = Calendar.getInstance()
    val then = Calendar.getInstance().apply { timeInMillis = at }
    val today = now.get(Calendar.YEAR) == then.get(Calendar.YEAR) &&
        now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR)
    val pattern = if (today) "HH:mm" else "MMM d"
    return SimpleDateFormat(pattern, Locale.getDefault()).format(Date(at))
}

@Composable
private fun BriefingEditorDialog(editor: BriefingEditor, callbacks: BriefingsCallbacks) {
    val theme = LocalJudeTheme.current
    AlertDialog(
        onDismissRequest = callbacks::closeEditor,
        title = {
            Text(
                text = stringResource(
                    if (editor.id == null) {
                        R.string.briefing_editor_add
                    } else {
                        R.string.briefing_editor_edit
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
                TextFieldRow(
                    label = stringResource(R.string.briefing_editor_name),
                    value = editor.name,
                    onValueChange = callbacks::setEditorName,
                    hint = stringResource(R.string.briefing_editor_name_hint),
                )
                PromptField(
                    value = editor.prompt,
                    onValueChange = callbacks::setEditorPrompt,
                )
                ActionRow(
                    title = stringResource(
                        R.string.briefing_editor_time,
                        BriefingPolicy.timeLabel(editor.hour, editor.minute),
                    ),
                    subtitle = "",
                    onClick = callbacks::pickEditorTime,
                    kind = ActionRowKind.Navigation,
                )
                ActionRow(
                    title = stringResource(
                        R.string.briefing_editor_days,
                        BriefingPolicy.daysLabel(editor.days),
                    ),
                    subtitle = "",
                    onClick = callbacks::openDaysPicker,
                    kind = ActionRowKind.Navigation,
                )
                SwitchRow(
                    title = stringResource(R.string.briefing_editor_speak),
                    subtitle = "",
                    checked = editor.speak,
                    onCheckedChange = callbacks::setEditorSpeak,
                )
                SwitchRow(
                    title = stringResource(R.string.briefing_editor_interrupt),
                    subtitle = "",
                    checked = editor.interrupt,
                    onCheckedChange = callbacks::setEditorInterrupt,
                )
                SwitchRow(
                    title = stringResource(R.string.briefing_editor_scheduled),
                    subtitle = "",
                    checked = editor.enabled,
                    onCheckedChange = callbacks::setEditorEnabled,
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
                editor.id?.let { id ->
                    TextButton(onClick = { callbacks.requestDelete(id) }) {
                        Text(
                            text = stringResource(R.string.briefing_editor_delete),
                            style = theme.type.ui,
                            color = theme.colors.danger,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = callbacks::saveEditor) {
                Text(stringResource(R.string.briefing_editor_save), style = theme.type.ui)
            }
        },
        dismissButton = {
            TextButton(onClick = callbacks::closeEditor) {
                Text(stringResource(R.string.briefing_editor_cancel), style = theme.type.ui)
            }
        },
    )
}

@Composable
private fun PromptField(value: String, onValueChange: (String) -> Unit) {
    val theme = LocalJudeTheme.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = dimensionResource(R.dimen.ui_row_vertical)),
    ) {
        Text(
            text = stringResource(R.string.briefing_editor_prompt),
            style = theme.type.bodyStrong,
        )
        Spacer(Modifier.height(dimensionResource(R.dimen.ui_field_gap)))
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth(),
            textStyle = theme.type.body.copy(color = theme.colors.textPrimary),
            placeholder = {
                Text(
                    text = stringResource(R.string.briefing_editor_prompt_hint),
                    style = theme.type.body,
                    color = theme.colors.textMuted,
                )
            },
            minLines = 3,
            maxLines = 6,
            shape = theme.shapes.input,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Sentences,
            ),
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
private fun editorErrorText(error: BriefingEditorError): String = stringResource(
    when (error) {
        BriefingEditorError.NAME_REQUIRED -> R.string.briefing_error_name
        BriefingEditorError.PROMPT_REQUIRED -> R.string.briefing_error_prompt
        BriefingEditorError.DAYS_REQUIRED -> R.string.briefing_error_days
        BriefingEditorError.TIME_INVALID -> R.string.briefing_error_time
    },
)

@Composable
private fun DaysDialog(draft: Set<Int>, callbacks: BriefingsCallbacks) {
    val theme = LocalJudeTheme.current
    AlertDialog(
        onDismissRequest = callbacks::cancelDays,
        title = { Text(stringResource(R.string.briefing_days_title), style = theme.type.title) },
        text = {
            Column {
                dayLabels.forEachIndexed { index, label ->
                    val day = index + 1
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { callbacks.toggleEditorDay(day) }
                            .padding(vertical = dimensionResource(R.dimen.space_4)),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = day in draft, onCheckedChange = null)
                        Text(text = stringResource(label), style = theme.type.body)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = callbacks::confirmDays, enabled = draft.isNotEmpty()) {
                Text(stringResource(R.string.briefing_days_done), style = theme.type.ui)
            }
        },
        dismissButton = {
            TextButton(onClick = callbacks::cancelDays) {
                Text(stringResource(R.string.briefing_editor_cancel), style = theme.type.ui)
            }
        },
    )
}

@Composable
private fun DeleteBriefingDialog(row: BriefingRow, callbacks: BriefingsCallbacks) {
    JudeDialog(
        title = stringResource(R.string.briefing_delete_title),
        text = stringResource(R.string.briefing_delete_message, row.name),
        confirmLabel = stringResource(R.string.briefing_delete_confirm),
        onConfirm = callbacks::confirmDelete,
        onDismiss = callbacks::cancelDelete,
        dismissLabel = stringResource(R.string.briefing_editor_cancel),
        destructive = true,
    )
}

private val dayLabels = listOf(
    R.string.briefing_day_monday,
    R.string.briefing_day_tuesday,
    R.string.briefing_day_wednesday,
    R.string.briefing_day_thursday,
    R.string.briefing_day_friday,
    R.string.briefing_day_saturday,
    R.string.briefing_day_sunday,
)

@Preview(showBackground = true)
@Composable
internal fun BriefingsScreenPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    BriefingsScreen(
        state = BriefingsUiState(enabled = true, briefings = listOf(previewBriefingRow)),
        onBack = {},
        callbacks = previewBriefingCallbacks,
    )
}

@Preview(showBackground = true)
@Composable
internal fun DeliverySectionPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    DeliverySection(state = BriefingsUiState(), callbacks = previewBriefingCallbacks)
}

@Preview(showBackground = true)
@Composable
internal fun BriefingEditorDialogPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    BriefingEditorDialog(
        editor = BriefingEditor(
            id = 1L,
            name = "Morning briefing",
            prompt = "Summarize my calendar and the weather.",
            speak = true,
        ),
        callbacks = previewBriefingCallbacks,
    )
}

@Preview(showBackground = true)
@Composable
internal fun PromptFieldPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    PromptField("Summarize my calendar and the weather.", {})
}

@Preview(showBackground = true)
@Composable
internal fun DaysDialogPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    DaysDialog(draft = setOf(1, 2, 3, 4, 5), callbacks = previewBriefingCallbacks)
}

@Preview(showBackground = true)
@Composable
internal fun DeleteBriefingDialogPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    DeleteBriefingDialog(row = previewBriefingRow, callbacks = previewBriefingCallbacks)
}

private val previewBriefingRow = BriefingRow(
    id = 1L,
    name = "Morning briefing",
    timeLabel = "07:00",
    daysLabel = "Mon–Fri",
    enabled = true,
    interrupt = false,
    lastRun = BriefingRunView(BriefingRunOutcome.DELIVERED, 1_700_000_000_000L, ""),
)

private val previewBriefingCallbacks = object : BriefingsCallbacks {}
