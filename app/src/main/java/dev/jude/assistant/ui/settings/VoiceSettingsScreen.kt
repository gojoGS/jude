package dev.jude.assistant.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import dev.jude.assistant.R
import dev.jude.assistant.theme.JudeTheme as JudeThemeKind
import dev.jude.assistant.ui.components.ActionRow
import dev.jude.assistant.ui.components.ActionRowKind
import dev.jude.assistant.ui.components.JudeScreen
import dev.jude.assistant.ui.components.Paragraph
import dev.jude.assistant.ui.components.SectionLabel
import dev.jude.assistant.ui.components.SwitchRow
import dev.jude.assistant.ui.theme.JudeTheme
import dev.jude.assistant.ui.theme.LocalJudeTheme
import dev.jude.assistant.voice.VoiceProfile

@Suppress("LongParameterList")
@Composable
fun VoiceSettingsScreen(
    state: VoiceSettingsUiState,
    onBack: () -> Unit,
    onAutoSend: (Boolean) -> Unit,
    onVadGate: (Boolean) -> Unit,
    onSpokenReplies: (Boolean) -> Unit,
    onSelectDefaultVoice: (String) -> Unit,
    onSelectLanguageVoice: (language: String, voice: String?) -> Unit,
    onSpeedChange: (Float) -> Unit,
    onPreview: (String) -> Unit,
    onClearPreviewError: () -> Unit,
    onContinuousMode: (Boolean) -> Unit,
) {
    var showDefaultVoice by remember { mutableStateOf(false) }
    var languagePicker by remember { mutableStateOf<String?>(null) }
    var showSpeed by remember { mutableStateOf(false) }

    JudeScreen(title = stringResource(R.string.voice_settings_title), onBack = onBack) {
        SectionLabel(stringResource(R.string.section_input))
        SwitchRow(
            title = stringResource(R.string.settings_voice_auto_send_title),
            subtitle = stringResource(R.string.settings_voice_auto_send_subtitle),
            checked = state.autoSend,
            onCheckedChange = onAutoSend,
        )
        SwitchRow(
            title = stringResource(R.string.settings_voice_wait_title),
            subtitle = stringResource(R.string.settings_voice_wait_subtitle),
            checked = state.vadGate,
            onCheckedChange = onVadGate,
        )
        SwitchRow(
            title = stringResource(R.string.settings_voice_hands_free_title),
            subtitle = stringResource(R.string.settings_voice_hands_free_subtitle),
            checked = state.continuousMode,
            onCheckedChange = onContinuousMode,
        )

        SectionLabel(stringResource(R.string.section_replies))
        SwitchRow(
            title = stringResource(R.string.settings_voice_speak_replies_title),
            subtitle = stringResource(R.string.settings_voice_speak_replies_subtitle),
            checked = state.spokenReplies,
            onCheckedChange = onSpokenReplies,
        )

        SectionLabel(stringResource(R.string.voice_section_voice))
        ActionRow(
            title = stringResource(R.string.voice_default_title),
            subtitle = stringResource(
                R.string.voice_default_subtitle,
                state.defaultVoice,
                VoiceProfile.character(state.defaultVoice),
            ),
            onClick = { showDefaultVoice = true },
            kind = ActionRowKind.Navigation,
        )
        ActionRow(
            title = stringResource(R.string.voice_english_title),
            subtitle = overrideSubtitle(state.englishVoice),
            onClick = { languagePicker = "en" },
            kind = ActionRowKind.Navigation,
        )
        ActionRow(
            title = stringResource(R.string.voice_hungarian_title),
            subtitle = overrideSubtitle(state.hungarianVoice),
            onClick = { languagePicker = "hu" },
            kind = ActionRowKind.Navigation,
        )
        ActionRow(
            title = stringResource(R.string.voice_speed_title),
            subtitle = stringResource(
                R.string.voice_speed_subtitle,
                VoiceProfile.speedLabel(state.speed),
            ),
            onClick = { showSpeed = true },
            kind = ActionRowKind.Navigation,
        )
        state.previewError?.let { error ->
            Paragraph(stringResource(R.string.voice_preview_error, error))
            TextButton(onClick = onClearPreviewError) {
                Text(stringResource(R.string.close))
            }
        }
    }

    if (showDefaultVoice) {
        VoicePickerDialog(
            title = stringResource(R.string.voice_pick_title_default),
            voices = state.voices,
            current = state.defaultVoice,
            allowDefault = false,
            onPick = { voice ->
                showDefaultVoice = false
                if (voice != null) {
                    onSelectDefaultVoice(voice)
                    onPreview("en")
                }
            },
            onDismiss = { showDefaultVoice = false },
        )
    }
    languagePicker?.let { language ->
        VoicePickerDialog(
            title = stringResource(
                R.string.voice_pick_title_language,
                languageName(language),
            ),
            voices = state.voices,
            current = if (language == "hu") state.hungarianVoice else state.englishVoice,
            allowDefault = true,
            onPick = { voice ->
                languagePicker = null
                onSelectLanguageVoice(language, voice)
                onPreview(language)
            },
            onDismiss = { languagePicker = null },
        )
    }
    if (showSpeed) {
        SpeedDialog(
            initial = state.speed,
            onSave = { speed ->
                showSpeed = false
                onSpeedChange(speed)
            },
            onPreview = { speed ->
                onSpeedChange(speed)
                onPreview("en")
            },
            onDismiss = { showSpeed = false },
        )
    }
}

@Composable
private fun overrideSubtitle(voice: String?): String = if (voice == null) {
    stringResource(R.string.voice_same_as_default)
} else {
    stringResource(R.string.voice_default_subtitle, voice, VoiceProfile.character(voice))
}

@Composable
private fun languageName(language: String): String = when (language) {
    "en" -> stringResource(R.string.voice_language_english)
    "hu" -> stringResource(R.string.voice_language_hungarian)
    else -> language.uppercase()
}

@Composable
private fun VoicePickerDialog(
    title: String,
    voices: List<VoiceProfile.Voice>,
    current: String?,
    allowDefault: Boolean,
    onPick: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val theme = LocalJudeTheme.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                if (allowDefault) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onPick(null) }
                            .padding(vertical = dimensionResource(R.dimen.space_8)),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = current == null, onClick = null)
                        Text(
                            text = stringResource(R.string.voice_same_as_default),
                            style = theme.type.body,
                        )
                    }
                }
                voices.forEach { voice ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onPick(voice.id) }
                            .padding(vertical = dimensionResource(R.dimen.space_8)),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = current == voice.id, onClick = null)
                        Text(
                            text = stringResource(
                                R.string.voice_voice_entry,
                                voice.id,
                                voice.character,
                            ),
                            style = theme.type.body,
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.connection_cancel))
            }
        },
    )
}

@Composable
private fun SpeedDialog(
    initial: Float,
    onSave: (Float) -> Unit,
    onPreview: (Float) -> Unit,
    onDismiss: () -> Unit,
) {
    var speed by remember { mutableFloatStateOf(initial) }
    val theme = LocalJudeTheme.current
    val hint = when {
        speed < 1f -> stringResource(R.string.voice_speed_hint_slower)
        speed > 1f -> stringResource(R.string.voice_speed_hint_faster)
        else -> stringResource(R.string.voice_speed_hint_normal)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.voice_speed_title)) },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = VoiceProfile.speedLabel(speed),
                    style = theme.type.bodyStrong,
                    modifier = Modifier.fillMaxWidth(),
                )
                Slider(
                    value = speed,
                    onValueChange = { speed = it },
                    valueRange = VoiceProfile.MIN_SPEED..VoiceProfile.MAX_SPEED,
                    steps = 11,
                )
                Text(text = hint, style = theme.type.bodySmall)
                Spacer(Modifier.height(dimensionResource(R.dimen.space_6)))
                TextButton(onClick = { onPreview(speed) }) {
                    Text(stringResource(R.string.voice_speed_preview))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(speed) }) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.connection_cancel))
            }
        },
    )
}

@Preview(showBackground = true)
@Composable
internal fun VoiceSettingsScreenPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    VoiceSettingsScreen(
        state = VoiceSettingsUiState(
            autoSend = true,
            vadGate = true,
            spokenReplies = true,
            continuousMode = false,
            defaultVoice = "Adrian",
            englishVoice = "Maya",
            hungarianVoice = null,
            speed = 1.1f,
            voices = VoiceProfile.VOICES,
            previewError = null,
        ),
        onBack = {},
        onAutoSend = {},
        onVadGate = {},
        onSpokenReplies = {},
        onSelectDefaultVoice = {},
        onSelectLanguageVoice = { _, _ -> },
        onSpeedChange = {},
        onPreview = {},
        onClearPreviewError = {},
        onContinuousMode = {},
    )
}

@Preview(showBackground = true)
@Composable
internal fun VoicePickerDialogPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    VoicePickerDialog(
        title = "Choose a voice",
        voices = VoiceProfile.VOICES,
        current = "Adrian",
        allowDefault = true,
        onPick = {},
        onDismiss = {},
    )
}

@Preview(showBackground = true)
@Composable
internal fun SpeedDialogPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    SpeedDialog(initial = 1.1f, onSave = {}, onPreview = {}, onDismiss = {})
}
