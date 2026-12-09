package dev.jude.assistant.ui.conversations

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import dev.jude.assistant.R
import dev.jude.assistant.backend.KnowledgeSnapshot
import dev.jude.assistant.theme.JudeTheme as JudeThemeKind
import dev.jude.assistant.ui.components.JudeDialog
import dev.jude.assistant.ui.theme.JudeTheme
import dev.jude.assistant.ui.theme.LocalJudeTheme

/** The editor or confirmation the knowledge pane currently has open. */
@Composable
internal fun KnowledgeDialogs(state: KnowledgeUiState, actions: KnowledgeActions) {
    val ready = state as? KnowledgeUiState.Ready ?: return
    val dialog = ready.dialog ?: return
    when (dialog) {
        is KnowledgeDialog.EditMemory -> EditTextDialog(
            title = stringResource(R.string.knowledge_edit_memory),
            message = dialog.key,
            value = dialog.value,
            hint = stringResource(R.string.knowledge_value_hint),
            problem = ready.dialogProblem,
            actions = actions,
        )

        is KnowledgeDialog.EditSuggestion -> EditTextDialog(
            title = stringResource(R.string.knowledge_edit_suggestion),
            message = dialog.key,
            value = dialog.value,
            hint = stringResource(R.string.knowledge_value_hint),
            problem = ready.dialogProblem,
            actions = actions,
        )

        is KnowledgeDialog.AddItem -> EditTextDialog(
            title = stringResource(R.string.knowledge_add_to_list, dialog.list),
            message = null,
            value = dialog.text,
            hint = stringResource(R.string.knowledge_item_hint),
            problem = ready.dialogProblem,
            actions = actions,
        )

        is KnowledgeDialog.Note -> NoteDialog(dialog, ready.dialogProblem, actions)
        is KnowledgeDialog.ConfirmDeleteMemory -> DeleteDialog(
            title = stringResource(R.string.knowledge_delete_memory_title),
            message = stringResource(R.string.knowledge_delete_memory_message, dialog.key),
            actions = actions,
        )

        is KnowledgeDialog.ConfirmDeleteNote -> DeleteDialog(
            title = stringResource(R.string.knowledge_delete_note_title),
            message = stringResource(R.string.knowledge_delete_note_message, dialog.title),
            actions = actions,
        )
    }
}

@Composable
private fun EditTextDialog(
    title: String,
    message: String?,
    value: String,
    hint: String,
    problem: DialogProblem?,
    actions: KnowledgeActions,
) {
    JudeDialog(
        title = title,
        text = message,
        confirmLabel = stringResource(R.string.conversations_save),
        onConfirm = actions.confirmDialog,
        onDismiss = actions.dismissDialog,
        dismissLabel = stringResource(R.string.confirmation_cancel),
    ) {
        JudeTextField(value = value, onValueChange = actions.changeDialogText, hint = hint)
        ProblemText(problem)
    }
}

@Composable
private fun NoteDialog(
    dialog: KnowledgeDialog.Note,
    problem: DialogProblem?,
    actions: KnowledgeActions,
) {
    val title = if (dialog.originalTitle == null) {
        stringResource(R.string.knowledge_new_note)
    } else {
        stringResource(R.string.knowledge_edit_note)
    }
    JudeDialog(
        title = title,
        confirmLabel = stringResource(R.string.conversations_save),
        onConfirm = actions.confirmDialog,
        onDismiss = actions.dismissDialog,
        dismissLabel = stringResource(R.string.confirmation_cancel),
    ) {
        JudeTextField(
            value = dialog.title,
            onValueChange = actions.changeDialogText,
            hint = stringResource(R.string.knowledge_note_title_hint),
        )
        JudeTextField(
            value = dialog.body,
            onValueChange = actions.changeDialogBody,
            hint = stringResource(R.string.knowledge_note_body_hint),
            multiline = true,
        )
        ProblemText(problem)
    }
}

@Composable
private fun DeleteDialog(title: String, message: String, actions: KnowledgeActions) {
    JudeDialog(
        title = title,
        text = message,
        confirmLabel = stringResource(R.string.knowledge_delete),
        onConfirm = actions.confirmDialog,
        onDismiss = actions.dismissDialog,
        dismissLabel = stringResource(R.string.confirmation_cancel),
        destructive = true,
    )
}

@Composable
private fun ProblemText(problem: DialogProblem?) {
    if (problem == null) return
    Text(
        text = stringResource(
            when (problem) {
                DialogProblem.Required -> R.string.knowledge_required
                DialogProblem.NoteNeedsBoth -> R.string.knowledge_note_required
            },
        ),
        modifier = Modifier.padding(top = dimensionResource(R.dimen.space_8)),
        style = LocalJudeTheme.current.type.bodySmall,
        color = LocalJudeTheme.current.colors.danger,
    )
}

@Preview(showBackground = true)
@Composable
internal fun KnowledgeDialogsPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    KnowledgeDialogs(
        state = KnowledgeUiState.Ready(
            snapshot = KnowledgeSnapshot(),
            dialog = KnowledgeDialog.Note(
                originalTitle = "Trip plan",
                title = "Trip plan",
                body = "Train to Vienna on Friday.",
            ),
            dialogProblem = DialogProblem.NoteNeedsBoth,
        ),
        actions = KnowledgeActions(),
    )
}

@Preview(showBackground = true)
@Composable
internal fun EditTextDialogPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    EditTextDialog(
        title = "Edit memory",
        message = "home",
        value = "Lives in Budapest",
        hint = "Value",
        problem = DialogProblem.Required,
        actions = KnowledgeActions(),
    )
}

@Preview(showBackground = true)
@Composable
internal fun NoteDialogPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    NoteDialog(
        dialog = KnowledgeDialog.Note(
            originalTitle = null,
            title = "Trip plan",
            body = "Train to Vienna on Friday.",
        ),
        problem = null,
        actions = KnowledgeActions(),
    )
}

@Preview(showBackground = true)
@Composable
internal fun KnowledgeDeleteDialogPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    DeleteDialog(title = "Delete memory?", message = "Delete \"home\"?", actions = KnowledgeActions())
}

@Preview(showBackground = true)
@Composable
internal fun ProblemTextPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    ProblemText(problem = DialogProblem.NoteNeedsBoth)
}
