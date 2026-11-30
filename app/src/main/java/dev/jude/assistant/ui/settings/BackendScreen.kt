package dev.jude.assistant.ui.settings

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import dev.jude.assistant.R
import dev.jude.assistant.backend.BackendSource
import dev.jude.assistant.backend.BackendUrlProblem
import dev.jude.assistant.ui.components.ActionRow
import dev.jude.assistant.ui.components.InfoRow
import dev.jude.assistant.ui.components.JudeScreen
import dev.jude.assistant.ui.components.Paragraph
import dev.jude.assistant.ui.components.SectionLabel
import dev.jude.assistant.ui.components.TextFieldRow
import dev.jude.assistant.ui.theme.LocalJudeTheme

@Composable
fun BackendScreen(
    state: BackendUiState,
    onBack: () -> Unit,
    onUrlChange: (String) -> Unit,
    onTokenChange: (String) -> Unit,
    onSave: () -> Unit,
    onTest: () -> Unit,
    onConsumeNotice: () -> Unit,
) {
    JudeScreen(title = stringResource(R.string.backend_settings_title), onBack = onBack) {
        SectionLabel(stringResource(R.string.section_connection))
        InfoRow(
            title = stringResource(R.string.settings_backend_source),
            subtitle = sourceLabel(state),
        )
        TextFieldRow(
            label = stringResource(R.string.settings_backend_url_label),
            value = state.url,
            onValueChange = onUrlChange,
            hint = stringResource(R.string.settings_backend_url_hint),
            keyboardType = KeyboardType.Uri,
        )
        TextFieldRow(
            label = stringResource(R.string.settings_backend_token_label),
            value = state.token,
            onValueChange = onTokenChange,
            hint = stringResource(R.string.settings_backend_token_hint),
            keyboardType = KeyboardType.Password,
        )
        ActionRow(
            title = stringResource(R.string.settings_backend_save),
            subtitle = stringResource(R.string.settings_backend_save_subtitle),
            onClick = onSave,
        )
        ActionRow(
            title = stringResource(R.string.settings_backend_test),
            subtitle = stringResource(R.string.settings_backend_test_subtitle),
            onClick = onTest,
        )
        if (!state.configured) {
            Paragraph(stringResource(R.string.settings_backend_release_note))
        }
        Paragraph(stringResource(R.string.settings_backend_token_note))
        state.notice?.let { notice ->
            NoticeLine(notice = notice, onConsume = onConsumeNotice)
        }
    }
}

@Composable
private fun sourceLabel(state: BackendUiState): String = stringResource(
    when {
        state.source == BackendSource.SAVED && state.configured ->
            R.string.settings_backend_source_saved
        state.source == BackendSource.SAVED ->
            R.string.settings_backend_source_saved_incomplete
        state.configured -> R.string.settings_backend_source_default
        else -> R.string.settings_backend_source_none
    },
)

@Composable
private fun NoticeLine(notice: BackendNotice, onConsume: () -> Unit) {
    val theme = LocalJudeTheme.current
    val (message, error) = when (notice) {
        BackendNotice.Saved -> stringResource(R.string.backend_settings_saved) to false
        is BackendNotice.InvalidUrl -> stringResource(
            when (notice.problem) {
                BackendUrlProblem.BLANK -> R.string.backend_settings_blank_url
                BackendUrlProblem.MALFORMED -> R.string.backend_settings_bad_url
                BackendUrlProblem.INSECURE -> R.string.backend_settings_insecure_url
            },
        ) to true
        BackendNotice.MissingToken -> stringResource(R.string.backend_settings_missing_token) to true
        BackendNotice.Testing -> stringResource(R.string.backend_settings_testing) to false
        BackendNotice.TestOk -> stringResource(R.string.backend_settings_test_ok) to false
        BackendNotice.TestFailed -> stringResource(R.string.backend_settings_test_failed) to true
    }
    if (error) {
        Text(
            text = message,
            color = theme.colors.danger,
            style = theme.type.bodySmall,
        )
        TextButton(onClick = onConsume) {
            Text(stringResource(R.string.close))
        }
    } else {
        Paragraph(message)
    }
}
