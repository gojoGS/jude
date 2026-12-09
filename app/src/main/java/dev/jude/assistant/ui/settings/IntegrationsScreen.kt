package dev.jude.assistant.ui.settings

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import dev.jude.assistant.R
import dev.jude.assistant.backend.BackendSource
import dev.jude.assistant.theme.JudeTheme as JudeThemeKind
import dev.jude.assistant.ui.components.ActionButton
import dev.jude.assistant.ui.components.ActionEmphasis
import dev.jude.assistant.ui.components.ActionRow
import dev.jude.assistant.ui.components.ActionRowKind
import dev.jude.assistant.ui.components.InfoRow
import dev.jude.assistant.ui.components.JudeScreen
import dev.jude.assistant.ui.components.Paragraph
import dev.jude.assistant.ui.components.SectionLabel
import dev.jude.assistant.ui.theme.JudeTheme

@Composable
fun IntegrationsScreen(
    state: IntegrationsUiState,
    onBack: () -> Unit,
    onOpenBackend: () -> Unit,
    onConnectSpotify: () -> Unit,
    onDisconnectSpotify: () -> Unit,
) {
    var showSpotifySetup by remember { mutableStateOf(false) }

    JudeScreen(title = stringResource(R.string.integrations_title), onBack = onBack) {
        SectionLabel(stringResource(R.string.section_spotify))
        ActionRow(
            title = stringResource(R.string.spotify),
            subtitle = spotifySummary(state),
            onClick = { showSpotifySetup = true },
            kind = ActionRowKind.Navigation,
        )
        if (state.spotifyConfigured) {
            if (state.spotifyConnected) {
                ActionButton(
                    label = stringResource(R.string.spotify_disconnect_title),
                    onClick = onDisconnectSpotify,
                    emphasis = ActionEmphasis.Danger,
                )
            } else {
                ActionButton(
                    label = stringResource(R.string.spotify_connect_title),
                    onClick = onConnectSpotify,
                    emphasis = ActionEmphasis.Primary,
                )
            }
        } else {
            Paragraph(stringResource(R.string.spotify_setup_text))
        }

        SectionLabel(stringResource(R.string.section_backend))
        ActionRow(
            title = stringResource(R.string.backend_settings_title),
            subtitle = backendSummary(state),
            onClick = onOpenBackend,
            kind = ActionRowKind.Navigation,
        )
        Paragraph(stringResource(R.string.integrations_backend_note))

        SectionLabel(stringResource(R.string.section_workspace))
        InfoRow(
            title = stringResource(R.string.integrations_workspace_title),
            subtitle = stringResource(R.string.integrations_workspace_subtitle),
        )
        Paragraph(stringResource(R.string.integrations_workspace_covers))
        if (!state.backendConfigured) {
            Paragraph(stringResource(R.string.integrations_workspace_needs_backend))
        }
        Paragraph(stringResource(R.string.integrations_workspace_writes))
    }

    if (showSpotifySetup) {
        AlertDialog(
            onDismissRequest = { showSpotifySetup = false },
            title = { Text(stringResource(R.string.spotify)) },
            text = { Text(spotifySetupText(state)) },
            confirmButton = {
                TextButton(onClick = { showSpotifySetup = false }) {
                    Text(stringResource(R.string.close))
                }
            },
        )
    }
}

@Composable
private fun spotifySummary(state: IntegrationsUiState): String = stringResource(
    when {
        !state.spotifyConfigured -> R.string.spotify_summary_unconfigured
        state.spotifyConnected -> R.string.spotify_summary_connected
        else -> R.string.spotify_summary_disconnected
    },
)

@Composable
private fun spotifySetupText(state: IntegrationsUiState): String = stringResource(
    when {
        !state.spotifyConfigured -> R.string.spotify_setup_text
        state.spotifyConnected -> R.string.spotify_setup_connected
        else -> R.string.spotify_setup_not_connected
    },
)

@Composable
private fun backendSummary(state: IntegrationsUiState): String = when {
    state.backendConfigured && state.backendSource == BackendSource.SAVED ->
        stringResource(R.string.backend_summary_saved, state.backendUrl)
    state.backendConfigured ->
        stringResource(R.string.backend_summary_default, state.backendUrl)
    state.backendSource == BackendSource.SAVED ->
        stringResource(R.string.backend_summary_blank)
    else -> stringResource(R.string.backend_summary_none)
}

@Preview(showBackground = true)
@Composable
internal fun IntegrationsScreenPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    IntegrationsScreen(
        state = IntegrationsUiState(
            spotifyConfigured = true,
            spotifyConnected = false,
            backendUrl = "https://jude.local:8443",
            backendSource = BackendSource.SAVED,
            backendConfigured = true,
        ),
        onBack = {},
        onOpenBackend = {},
        onConnectSpotify = {},
        onDisconnectSpotify = {},
    )
}
