package dev.jude.assistant.ui.mcp

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import dev.jude.assistant.R
import dev.jude.assistant.backend.McpServerRow
import dev.jude.assistant.ui.components.ActionButton
import dev.jude.assistant.ui.components.ActionEmphasis
import dev.jude.assistant.ui.components.ActionRow
import dev.jude.assistant.ui.components.ActionRowKind
import dev.jude.assistant.ui.components.ErrorState
import dev.jude.assistant.ui.components.InfoRow
import dev.jude.assistant.ui.components.JudeDialog
import dev.jude.assistant.ui.components.JudeScreen
import dev.jude.assistant.ui.components.LoadingState
import dev.jude.assistant.ui.components.Paragraph
import dev.jude.assistant.ui.components.SectionLabel
import dev.jude.assistant.ui.components.SwitchRow
import dev.jude.assistant.ui.components.TextFieldRow
import dev.jude.assistant.theme.JudeTheme as JudeThemeKind
import dev.jude.assistant.ui.theme.JudeTheme
import dev.jude.assistant.ui.theme.LocalJudeTheme

@Composable
internal fun McpScreen(
    state: McpUiState,
    onBack: () -> Unit,
    actions: McpActions,
) {
    JudeScreen(title = stringResource(R.string.mcp_title), onBack = onBack) {
        when (state) {
            McpUiState.Loading -> LoadingState(stringResource(R.string.mcp_loading))

            is McpUiState.Failed -> ErrorState(
                title = stringResource(R.string.mcp_failed_title),
                subtitle = state.message.ifBlank { stringResource(R.string.mcp_failed_unknown) },
                retryLabel = stringResource(R.string.mcp_retry),
                onRetry = actions.retry,
            )

            is McpUiState.Ready -> McpReady(state = state, actions = actions)
        }
    }

    val ready = state as? McpUiState.Ready
    ready?.form?.let { form -> McpFormDialog(form = form, actions = actions) }
    ready?.deleting?.let { server ->
        DeleteDialog(server = server, actions = actions)
    }
}

@Composable
private fun McpReady(state: McpUiState.Ready, actions: McpActions) {
    if (!state.paired) {
        SectionLabel(stringResource(R.string.section_connection))
        InfoRow(
            title = stringResource(R.string.mcp_not_paired_title),
            subtitle = stringResource(R.string.mcp_not_paired_body),
        )
        ActionRow(
            title = stringResource(R.string.mcp_open_connection),
            subtitle = stringResource(R.string.mcp_open_connection_subtitle),
            onClick = actions.openConnection,
            kind = ActionRowKind.Navigation,
        )
        return
    }

    SectionLabel(stringResource(R.string.mcp_section_servers))
    ActionRow(
        title = stringResource(R.string.mcp_add_title),
        subtitle = stringResource(R.string.mcp_add_subtitle),
        onClick = actions.addServer,
        kind = ActionRowKind.Navigation,
    )
    state.notice?.let { notice ->
        InfoRow(
            title = stringResource(R.string.mcp_status_title),
            subtitle = mcpNoticeText(notice),
        )
    }

    when {
        state.error != null -> {
            InfoRow(
                title = stringResource(R.string.mcp_failed_title),
                subtitle = state.error.ifBlank { stringResource(R.string.mcp_failed_unknown) },
            )
            ActionButton(
                label = stringResource(R.string.mcp_retry),
                onClick = actions.retry,
                emphasis = ActionEmphasis.Primary,
            )
        }

        state.servers.isEmpty() && state.loading ->
            Paragraph(stringResource(R.string.mcp_loading))

        state.servers.isEmpty() -> Paragraph(stringResource(R.string.mcp_empty))

        else -> state.servers.forEach { server -> ServerRows(server = server, actions = actions) }
    }

    SectionLabel(stringResource(R.string.mcp_section_restart))
    ActionButton(
        label = stringResource(R.string.mcp_restart_title),
        onClick = actions.restart,
        emphasis = ActionEmphasis.Danger,
    )
    Paragraph(stringResource(R.string.mcp_restart_note))
}

@Composable
private fun ServerRows(server: McpServerRow, actions: McpActions) {
    SwitchRow(
        title = server.name,
        subtitle = serverSubtitle(server),
        checked = server.enabled,
        onCheckedChange = { checked -> actions.setEnabled(server, checked) },
    )
    ActionRow(
        title = stringResource(R.string.mcp_edit_title),
        subtitle = stringResource(R.string.mcp_edit_subtitle),
        onClick = { actions.editServer(server) },
        kind = ActionRowKind.Navigation,
    )
    ActionButton(
        label = stringResource(R.string.mcp_delete_title),
        onClick = { actions.requestDelete(server) },
        emphasis = ActionEmphasis.Danger,
    )
    if (server.connected && server.toolNames.isNotEmpty()) {
        InfoRow(
            title = stringResource(R.string.mcp_tools_title),
            subtitle = server.toolNames.joinToString(", "),
        )
    }
}

@Composable
private fun serverSubtitle(server: McpServerRow): String {
    val state = when {
        !server.enabled -> stringResource(R.string.mcp_state_off)
        server.connected && server.toolsKnown -> pluralStringResource(
            R.plurals.mcp_state_connected,
            server.toolCount,
            server.toolCount,
        )
        server.connected -> stringResource(R.string.mcp_state_tools_unknown)
        else -> stringResource(R.string.mcp_state_not_connected)
    }
    val token = if (server.hasToken) {
        stringResource(R.string.mcp_token_saved)
    } else {
        stringResource(R.string.mcp_no_token)
    }
    val separator = stringResource(R.string.mcp_dot_separator)
    return listOf(server.url, state, token).joinToString(separator)
}

@Composable
private fun mcpNoticeText(notice: McpNotice): String = when (notice) {
    McpNotice.Saved -> stringResource(R.string.mcp_saved)
    McpNotice.Deleted -> stringResource(R.string.mcp_deleted)
    is McpNotice.ToggleFailed -> notice.reason
        ?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.mcp_toggle_failed)
    is McpNotice.DeleteFailed -> notice.reason
        ?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.mcp_delete_failed)
    is McpNotice.RestartDone -> notice.message
    is McpNotice.RestartFailed -> stringResource(R.string.mcp_restart_failed, notice.reason)
}

@Composable
private fun McpFormDialog(form: McpForm, actions: McpActions) {
    val theme = LocalJudeTheme.current
    JudeDialog(
        title = stringResource(
            if (form.serverId == null) R.string.mcp_add_title else R.string.mcp_edit_title,
        ),
        confirmLabel = stringResource(R.string.mcp_save),
        onConfirm = actions.submitForm,
        onDismiss = actions.dismissForm,
        dismissLabel = stringResource(R.string.mcp_cancel),
        content = {
            TextFieldRow(
                label = stringResource(R.string.mcp_form_name),
                value = form.name,
                onValueChange = actions.changeName,
                hint = stringResource(R.string.mcp_form_name_hint),
            )
            TextFieldRow(
                label = stringResource(R.string.mcp_form_url),
                value = form.url,
                onValueChange = actions.changeUrl,
                hint = stringResource(R.string.mcp_form_url_hint),
                keyboardType = KeyboardType.Uri,
            )
            TextFieldRow(
                label = stringResource(R.string.mcp_form_token),
                value = form.token,
                onValueChange = actions.changeToken,
                hint = stringResource(
                    if (form.hadToken) {
                        R.string.mcp_form_token_edit
                    } else {
                        R.string.mcp_form_token_new
                    },
                ),
                keyboardType = KeyboardType.Password,
            )
            form.error?.let { error ->
                Text(
                    text = formErrorText(error),
                    style = theme.type.bodySmall,
                    color = theme.colors.danger,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
    )
}

@Composable
private fun formErrorText(error: McpFormError): String = when (error) {
    McpFormError.Required -> stringResource(R.string.mcp_form_required)
    is McpFormError.Message -> error.text
        ?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.mcp_save_failed)
}

@Composable
private fun DeleteDialog(server: McpServerRow, actions: McpActions) {
    JudeDialog(
        title = stringResource(R.string.mcp_delete_confirm_title, server.name),
        text = stringResource(R.string.mcp_delete_confirm_body),
        confirmLabel = stringResource(R.string.mcp_delete_action),
        onConfirm = actions.confirmDelete,
        onDismiss = actions.cancelDelete,
        dismissLabel = stringResource(R.string.mcp_cancel),
        destructive = true,
    )
}

private val PreviewMcpServer = McpServerRow(
    id = "server-1",
    name = "home-assistant",
    url = "http://192.168.1.20:8123/mcp",
    enabled = true,
    hasToken = true,
    connected = true,
    toolCount = 8,
    toolNames = listOf("turn_on", "turn_off"),
    toolsKnown = true,
)

private val PreviewMcpReady = McpUiState.Ready(
    paired = true,
    servers = listOf(PreviewMcpServer),
    notice = McpNotice.Saved,
)

@Preview(showBackground = true)
@Composable
internal fun McpScreenPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    McpScreen(state = PreviewMcpReady, onBack = {}, actions = McpActions())
}

@Preview(showBackground = true)
@Composable
internal fun McpReadyPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    McpReady(state = PreviewMcpReady, actions = McpActions())
}

@Preview(showBackground = true)
@Composable
internal fun ServerRowsPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    ServerRows(server = PreviewMcpServer, actions = McpActions())
}

@Preview(showBackground = true)
@Composable
internal fun McpFormDialogPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    McpFormDialog(
        form = McpForm(
            serverId = "server-1",
            name = "home-assistant",
            url = "http://192.168.1.20:8123/mcp",
            token = "",
            hadToken = true,
            error = McpFormError.Message("Connection refused"),
        ),
        actions = McpActions(),
    )
}

@Preview(showBackground = true)
@Composable
internal fun DeleteDialogPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    DeleteDialog(server = PreviewMcpServer, actions = McpActions())
}
