package dev.jude.assistant.ui.conversations

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import dev.jude.assistant.R
import dev.jude.assistant.reminders.ReminderLogic
import dev.jude.assistant.theme.JudeTheme as JudeThemeKind
import dev.jude.assistant.ui.components.JudeDialog
import dev.jude.assistant.ui.theme.JudeTheme
import dev.jude.assistant.ui.theme.LocalJudeTheme
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private fun dateFormat(): DateTimeFormatter =
    DateTimeFormatter.ofPattern("EEE, MMM d", Locale.getDefault())

private fun timeFormat(): DateTimeFormatter =
    DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())

/** The reminder editor, its date/time/repeat pickers, and the delete confirmation. */
@Composable
internal fun RemindersDialogs(state: RemindersUiState, actions: RemindersActions) {
    state.editor?.let { editor ->
        ReminderEditorDialog(editor, actions)
        ReminderPickerEffects(editor, actions)
        if (editor.picker == ReminderPicker.Repeat) {
            RepeatDialog(editor, actions)
        }
    }
    state.delete?.let { target -> ReminderDeleteDialog(target, actions) }
}

@Composable
private fun ReminderEditorDialog(editor: ReminderEditor, actions: RemindersActions) {
    val date = LocalDate.of(editor.year, editor.month, editor.day)
    val time = LocalTime.of(editor.hour, editor.minute)
    JudeDialog(
        title = stringResource(
            if (editor.id == null) R.string.reminder_new_title else R.string.reminder_edit_title,
        ),
        confirmLabel = stringResource(R.string.conversations_save),
        onConfirm = actions.save,
        onDismiss = actions.dismissEditor,
        dismissLabel = stringResource(R.string.confirmation_cancel),
    ) {
        JudeTextField(
            value = editor.title,
            onValueChange = actions.changeTitle,
            hint = stringResource(R.string.reminder_title_hint),
        )
        JudeTextField(
            value = editor.note,
            onValueChange = actions.changeNote,
            hint = stringResource(R.string.reminder_note_hint),
            multiline = true,
        )
        ReminderPickerRow(
            text = stringResource(R.string.reminder_date_row, date.format(dateFormat())),
            onClick = { actions.openPicker(ReminderPicker.Date) },
        )
        ReminderPickerRow(
            text = stringResource(R.string.reminder_time_row, time.format(timeFormat())),
            onClick = { actions.openPicker(ReminderPicker.Time) },
        )
        ReminderPickerRow(
            text = stringResource(
                R.string.reminder_repeat_row,
                ReminderLogic.repeatText(editor.days),
            ),
            onClick = { actions.openPicker(ReminderPicker.Repeat) },
        )
        ReminderProblemText(editor.problem)
    }
}

/**
 * The activity opened the platform date and time pickers; the same dialogs are opened here, but
 * the chosen values land in the view model so a rotation keeps the editor intact.
 */
@Composable
private fun ReminderPickerEffects(editor: ReminderEditor, actions: RemindersActions) {
    val picker = editor.picker ?: return
    val context = LocalContext.current
    LaunchedEffect(picker) {
        when (picker) {
            ReminderPicker.Date -> DatePickerDialog(
                context,
                { _, year, month, day -> actions.setDate(year, month + 1, day) },
                editor.year,
                editor.month - 1,
                editor.day,
            ).apply {
                setOnDismissListener { actions.closePicker() }
            }.show()

            ReminderPicker.Time -> TimePickerDialog(
                context,
                { _, hour, minute -> actions.setTime(hour, minute) },
                editor.hour,
                editor.minute,
                true,
            ).apply {
                setOnDismissListener { actions.closePicker() }
            }.show()

            ReminderPicker.Repeat -> Unit
        }
    }
}

@Composable
private fun RepeatDialog(editor: ReminderEditor, actions: RemindersActions) {
    val theme = LocalJudeTheme.current
    val days = stringArrayResource(R.array.reminder_days)
    JudeDialog(
        title = stringResource(R.string.reminder_repeat_title),
        confirmLabel = stringResource(R.string.reminder_repeat_done),
        onConfirm = actions.confirmRepeat,
        onDismiss = actions.closePicker,
        dismissLabel = stringResource(R.string.confirmation_cancel),
    ) {
        days.forEachIndexed { index, name ->
            val day = index + 1
            val checked = day in editor.repeatDraft
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { actions.setRepeatDay(day, !checked) }
                    .padding(vertical = dimensionResource(R.dimen.space_4)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(
                    checked = checked,
                    onCheckedChange = { value -> actions.setRepeatDay(day, value) },
                )
                Text(
                    text = name,
                    modifier = Modifier.padding(start = dimensionResource(R.dimen.space_8)),
                    style = theme.type.body,
                )
            }
        }
    }
}

@Composable
private fun ReminderPickerRow(text: String, onClick: () -> Unit) {
    val theme = LocalJudeTheme.current
    Text(
        text = text,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = dimensionResource(R.dimen.space_8))
            .clip(theme.shapes.input)
            .background(theme.colors.surfaceHigh)
            .border(
                width = dimensionResource(R.dimen.space_1),
                color = theme.colors.stroke,
                shape = theme.shapes.input,
            )
            .clickable(onClick = onClick)
            .semantics { role = Role.Button }
            .padding(
                horizontal = dimensionResource(R.dimen.space_14),
                vertical = dimensionResource(R.dimen.space_12),
            ),
        style = theme.type.body,
        color = theme.colors.textPrimary,
    )
}

@Composable
private fun ReminderProblemText(problem: ReminderProblem?) {
    if (problem == null) return
    val text = when (problem) {
        ReminderProblem.TitleMissing -> stringResource(R.string.reminder_title_missing)
        ReminderProblem.TitleTooLong ->
            pluralStringResource(R.plurals.reminder_title_too_long, ReminderLogic.MAX_TEXT, ReminderLogic.MAX_TEXT)
        ReminderProblem.NoteTooLong ->
            pluralStringResource(R.plurals.reminder_note_too_long, ReminderLogic.MAX_NOTE, ReminderLogic.MAX_NOTE)
    }
    Text(
        text = text,
        modifier = Modifier.padding(top = dimensionResource(R.dimen.space_8)),
        style = LocalJudeTheme.current.type.bodySmall,
        color = LocalJudeTheme.current.colors.danger,
    )
}

@Composable
private fun ReminderDeleteDialog(target: ReminderDeleteTarget, actions: RemindersActions) {
    val name = target.title.ifBlank { stringResource(R.string.reminder_delete_fallback) }
    JudeDialog(
        title = stringResource(R.string.reminder_delete_title),
        text = stringResource(R.string.reminder_delete_message, name),
        confirmLabel = stringResource(R.string.knowledge_delete),
        onConfirm = actions.confirmDelete,
        onDismiss = actions.dismissDelete,
        dismissLabel = stringResource(R.string.confirmation_cancel),
        destructive = true,
    )
}

@Preview(showBackground = true)
@Composable
internal fun RemindersDialogsPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    RemindersDialogs(
        state = RemindersUiState(
            editor = ReminderEditor(
                kind = ReminderLogic.KIND_TASK,
                title = "Call Anna",
                year = 2026,
                month = 12,
                day = 7,
                hour = 9,
                minute = 0,
            ),
            delete = ReminderDeleteTarget(id = 2L, title = "Water the plants"),
        ),
        actions = RemindersActions(),
    )
}

@Preview(showBackground = true)
@Composable
internal fun ReminderEditorDialogPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    ReminderEditorDialog(
        editor = ReminderEditor(
            kind = ReminderLogic.KIND_TASK,
            title = "Call Anna",
            note = "Ask about the weekend",
            year = 2026,
            month = 12,
            day = 7,
            hour = 9,
            minute = 30,
            days = listOf(1, 3, 5),
            problem = ReminderProblem.TitleMissing,
        ),
        actions = RemindersActions(),
    )
}

@Preview(showBackground = true)
@Composable
internal fun RepeatDialogPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    RepeatDialog(
        editor = ReminderEditor(
            kind = ReminderLogic.KIND_TASK,
            year = 2026,
            month = 12,
            day = 7,
            hour = 9,
            minute = 0,
            repeatDraft = setOf(1, 3, 5),
            picker = ReminderPicker.Repeat,
        ),
        actions = RemindersActions(),
    )
}

@Preview(showBackground = true)
@Composable
internal fun ReminderPickerRowPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    ReminderPickerRow(text = "Date \u00b7 Mon, Dec 7", onClick = {})
}

@Preview(showBackground = true)
@Composable
internal fun ReminderProblemTextPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    ReminderProblemText(problem = ReminderProblem.TitleMissing)
}

@Preview(showBackground = true)
@Composable
internal fun ReminderDeleteDialogPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    ReminderDeleteDialog(
        target = ReminderDeleteTarget(id = 2L, title = "Water the plants"),
        actions = RemindersActions(),
    )
}
