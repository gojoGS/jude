package dev.jude.assistant.ui.conversations

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import dev.jude.assistant.R
import dev.jude.assistant.theme.JudeTheme as JudeThemeKind
import dev.jude.assistant.ui.components.JudeDialog
import dev.jude.assistant.ui.theme.JudeTheme
import dev.jude.assistant.ui.theme.LocalJudeTheme

/** The row menu, the rename editor, and the delete confirmation for the chats pane. */
@Composable
internal fun ChatsDialogs(state: ChatsUiState, actions: ChatsActions) {
    state.actionSheet?.let { target -> ActionsDialog(target, actions) }
    state.rename?.let { rename -> RenameDialog(rename, actions) }
    state.delete?.let { delete -> DeleteDialog(delete, actions) }
}

@Composable
private fun ActionsDialog(target: ChatsActionTarget, actions: ChatsActions) {
    val theme = LocalJudeTheme.current
    AlertDialog(
        onDismissRequest = actions.dismissActions,
        title = { Text(text = target.title, style = theme.type.title) },
        text = {
            Column {
                MenuAction(stringResource(R.string.conversations_rename), theme.colors.link) {
                    actions.requestRename(target)
                }
                MenuAction(
                    label = stringResource(
                        if (target.pinned) R.string.conversations_unpin else R.string.conversations_pin,
                    ),
                    color = theme.colors.link,
                ) {
                    actions.togglePin(target)
                }
                MenuAction(stringResource(R.string.conversations_share), theme.colors.link) {
                    actions.share(target)
                }
                if (!target.active) {
                    MenuAction(stringResource(R.string.conversations_delete), theme.colors.danger) {
                        actions.requestDelete(target)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = actions.dismissActions) {
                Text(text = stringResource(R.string.confirmation_cancel), style = theme.type.ui)
            }
        },
    )
}

@Composable
private fun MenuAction(label: String, color: Color, onClick: () -> Unit) {
    val theme = LocalJudeTheme.current
    Text(
        text = label,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .semantics { role = Role.Button }
            .padding(vertical = dimensionResource(R.dimen.space_12)),
        style = theme.type.ui,
        color = color,
    )
}

@Composable
private fun RenameDialog(rename: ChatsRename, actions: ChatsActions) {
    JudeDialog(
        title = stringResource(R.string.conversations_rename_title),
        confirmLabel = stringResource(R.string.conversations_save),
        onConfirm = actions.confirmRename,
        onDismiss = actions.cancelRename,
        dismissLabel = stringResource(R.string.confirmation_cancel),
    ) {
        JudeTextField(
            value = rename.input,
            onValueChange = actions.changeRename,
            hint = stringResource(R.string.conversations_rename_title),
        )
    }
}

@Composable
private fun DeleteDialog(delete: ChatsDeleteTarget, actions: ChatsActions) {
    JudeDialog(
        title = stringResource(R.string.conversation_delete_title),
        text = stringResource(R.string.conversation_delete_message, delete.title),
        confirmLabel = stringResource(R.string.conversation_delete_confirm),
        onConfirm = actions.confirmDelete,
        onDismiss = actions.cancelDelete,
        dismissLabel = stringResource(R.string.confirmation_cancel),
        destructive = true,
    )
}

@Preview(showBackground = true)
@Composable
internal fun ChatsDialogsPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    ChatsDialogs(
        state = ChatsUiState(
            actionSheet = ChatsActionTarget(
                id = "conv-1",
                title = "Dentist booking",
                pinned = true,
                active = false,
            ),
        ),
        actions = ChatsActions(),
    )
}

@Preview(showBackground = true)
@Composable
internal fun ActionsDialogPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    ActionsDialog(
        target = ChatsActionTarget(
            id = "conv-1",
            title = "Dentist booking",
            pinned = false,
            active = true,
        ),
        actions = ChatsActions(),
    )
}

@Preview(showBackground = true)
@Composable
internal fun MenuActionPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    MenuAction(label = "Rename", color = Color.White, onClick = {})
}

@Preview(showBackground = true)
@Composable
internal fun RenameDialogPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    RenameDialog(
        rename = ChatsRename(id = "conv-1", input = "Dentist booking"),
        actions = ChatsActions(),
    )
}

@Preview(showBackground = true)
@Composable
internal fun ChatsDeleteDialogPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    DeleteDialog(
        delete = ChatsDeleteTarget(id = "conv-1", title = "Dentist booking"),
        actions = ChatsActions(),
    )
}
