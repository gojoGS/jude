package dev.jude.assistant.ui.settings

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dev.jude.assistant.R
import dev.jude.assistant.ui.components.ActionRow
import dev.jude.assistant.ui.components.ActionRowKind
import dev.jude.assistant.ui.components.JudeScreen
import dev.jude.assistant.ui.components.Paragraph
import dev.jude.assistant.ui.components.SectionLabel
import dev.jude.assistant.ui.components.SwitchRow

@Composable
fun ScreenAwarenessScreen(
    state: ScreenAwarenessUiState,
    onBack: () -> Unit,
    onOpenAccessSettings: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    onToggleAsk: (Boolean) -> Unit,
    onBlockedApps: () -> Unit,
    onDismissPermissionPrompt: () -> Unit,
) {
    JudeScreen(title = stringResource(R.string.screen_awareness_title), onBack = onBack) {
        SectionLabel(stringResource(R.string.screen_awareness_section_about))
        Paragraph(stringResource(R.string.screen_awareness_about))

        SectionLabel(stringResource(R.string.screen_awareness_section_access))
        ActionRow(
            title = stringResource(R.string.screen_awareness_access_title),
            subtitle = accessSummary(state.access),
            onClick = onOpenAccessSettings,
            kind = ActionRowKind.Navigation,
        )

        SectionLabel(stringResource(R.string.screen_awareness_section_opt_in))
        SwitchRow(
            title = stringResource(R.string.screen_awareness_allow_title),
            subtitle = stringResource(R.string.screen_awareness_allow_subtitle),
            checked = state.enabled,
            onCheckedChange = onToggleEnabled,
        )
        SwitchRow(
            title = stringResource(R.string.screen_awareness_ask_title),
            subtitle = stringResource(R.string.screen_awareness_ask_subtitle),
            checked = state.askEveryTime,
            onCheckedChange = onToggleAsk,
        )

        SectionLabel(stringResource(R.string.screen_awareness_section_apps))
        ActionRow(
            title = stringResource(R.string.screen_awareness_blocked_title),
            subtitle = blockedSummary(state.blockedCount),
            onClick = onBlockedApps,
            kind = ActionRowKind.Navigation,
        )

        SectionLabel(stringResource(R.string.screen_awareness_section_notes))
        Paragraph(stringResource(R.string.screen_awareness_note_trigger))
        Paragraph(stringResource(R.string.screen_awareness_note_safe))
        Paragraph(stringResource(R.string.screen_awareness_note_share))
    }

    if (state.permissionPrompt) {
        AlertDialog(
            onDismissRequest = onDismissPermissionPrompt,
            title = { Text(stringResource(R.string.screen_awareness_permission_title)) },
            text = { Text(stringResource(R.string.screen_awareness_permission_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onOpenAccessSettings()
                        onDismissPermissionPrompt()
                    },
                ) {
                    Text(stringResource(R.string.screen_awareness_permission_open))
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissPermissionPrompt) {
                    Text(stringResource(R.string.close))
                }
            },
        )
    }
}

@Composable
private fun accessSummary(access: ScreenAwarenessAccess): String {
    val detail = stringResource(
        when (access) {
            ScreenAwarenessAccess.GRANTED -> R.string.screen_awareness_access_granted
            ScreenAwarenessAccess.DISCONNECTED -> R.string.screen_awareness_access_disconnected
            ScreenAwarenessAccess.MISSING -> R.string.screen_awareness_access_missing
        },
    )
    val template = if (access == ScreenAwarenessAccess.GRANTED) {
        R.string.access_granted
    } else {
        R.string.access_missing
    }
    return stringResource(template, detail)
}

@Composable
private fun blockedSummary(count: Int): String {
    if (count == 0) return stringResource(R.string.screen_awareness_blocked_none)
    return pluralStringResource(
        R.plurals.screen_awareness_blocked_count,
        count,
        count,
    )
}
