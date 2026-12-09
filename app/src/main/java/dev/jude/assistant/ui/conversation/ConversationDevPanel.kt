package dev.jude.assistant.ui.conversation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import dev.jude.assistant.R
import dev.jude.assistant.theme.JudeTheme as JudeThemeKind
import dev.jude.assistant.ui.theme.JudeTheme
import dev.jude.assistant.ui.theme.LocalJudeTheme

/**
 * The developer voice tests: short and long speech, plus the English and Hungarian loopback pairs.
 *
 * Only reachable through the hidden entry flag; it exists so a real device can exercise the speech
 * stack without a build-time toggle.
 */

@Composable
internal fun DevTestsDialog(actions: ConversationActions) {
    val theme = LocalJudeTheme.current
    val shortPhrase = stringResource(R.string.conversation_dev_speak_short)
    val longPhrase = stringResource(R.string.conversation_dev_speak_long)
    val englishPhrase = stringResource(R.string.conversation_dev_loopback_en)
    val hungarianPhrase = stringResource(R.string.conversation_dev_loopback_hu)
    AlertDialog(
        onDismissRequest = actions::dismissDevPanel,
        title = { Text(stringResource(R.string.settings_developer_tests), style = theme.type.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.space_4))) {
                DevOption(stringResource(R.string.dev_tests_speak)) {
                    actions.devSpeak(shortPhrase, DEV_LANGUAGE_EN)
                    actions.dismissDevPanel()
                }
                DevOption(stringResource(R.string.dev_tests_speak_long)) {
                    actions.devSpeak(longPhrase, DEV_LANGUAGE_EN)
                    actions.dismissDevPanel()
                }
                DevOption(stringResource(R.string.dev_tests_loopback_en)) {
                    actions.devLoopback(englishPhrase, DEV_LANGUAGE_EN)
                    actions.dismissDevPanel()
                }
                DevOption(stringResource(R.string.dev_tests_loopback_hu)) {
                    actions.devLoopback(hungarianPhrase, DEV_LANGUAGE_HU)
                    actions.dismissDevPanel()
                }
            }
        },
        confirmButton = {
            TextButton(onClick = actions::dismissDevPanel) {
                Text(stringResource(R.string.close), style = theme.type.ui)
            }
        },
    )
}

@Composable
private fun DevOption(text: String, onClick: () -> Unit) {
    val theme = LocalJudeTheme.current
    Text(
        text = text,
        style = theme.type.ui,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = dimensionResource(R.dimen.space_12)),
    )
}

internal const val DEV_LANGUAGE_EN = "en"

internal const val DEV_LANGUAGE_HU = "hu"

@Preview(showBackground = true)
@Composable
internal fun DevTestsDialogPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    DevTestsDialog(actions = PreviewConversationActions)
}

@Preview(showBackground = true)
@Composable
internal fun DevOptionPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    DevOption(text = "Speak a short phrase", onClick = {})
}
