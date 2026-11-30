package dev.jude.assistant.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dev.jude.assistant.theme.JudeTheme as JudeThemeId
import dev.jude.assistant.ui.theme.JudeTheme
import dev.jude.assistant.voice.VoiceProfile
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VoiceSettingsScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private fun state(previewError: String? = null) = VoiceSettingsUiState(
        autoSend = false,
        vadGate = true,
        continuousMode = false,
        spokenReplies = true,
        defaultVoice = "Adrian",
        englishVoice = null,
        hungarianVoice = "Maya",
        speed = 1f,
        voices = VoiceProfile.VOICES,
        previewError = previewError,
    )

    @Test
    fun `loaded voice settings are shown`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                VoiceSettingsScreen(
                    state = state(),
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
        }
        compose.onNodeWithText("Send after a pause").assertExists()
        compose.onNodeWithText("Speak replies").assertExists()
        compose.onNodeWithText("Adrian · Deep, authoritative male").assertExists()
        compose.onNodeWithText("English voice").assertExists()
        compose.onNodeWithText("Same as default").assertExists()
        compose.onNodeWithText("Maya · Warm, steady female").assertExists()
        compose.onNodeWithText("1.00× · between 0.70× and 1.30×").assertExists()
    }

    @Test
    fun `auto send switch reports its new value`() {
        var autoSend: Boolean? = null
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                var current by remember { mutableStateOf(state()) }
                VoiceSettingsScreen(
                    state = current,
                    onBack = {},
                    onAutoSend = {
                        autoSend = it
                        current = current.copy(autoSend = it)
                    },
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
        }
        compose.onAllNodes(isToggleable())[0].performClick()
        compose.onAllNodes(isToggleable())[0].assertIsOn()
        assertEquals(true, autoSend)
    }

    @Test
    fun `hands-free switch explains itself and reports its new value`() {
        var handsFree: Boolean? = null
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                var current by remember { mutableStateOf(state()) }
                VoiceSettingsScreen(
                    state = current,
                    onBack = {},
                    onAutoSend = {},
                    onVadGate = {},
                    onSpokenReplies = {},
                    onSelectDefaultVoice = {},
                    onSelectLanguageVoice = { _, _ -> },
                    onSpeedChange = {},
                    onPreview = {},
                    onClearPreviewError = {},
                    onContinuousMode = {
                        handsFree = it
                        current = current.copy(continuousMode = it)
                    },
                )
            }
        }
        compose.onNodeWithText(
            "After each reply the mic reopens for a follow-up, " +
                "then closes after a few seconds of silence.",
        ).assertExists()
        compose.onAllNodes(isToggleable())[2].performScrollTo().performClick()
        compose.onAllNodes(isToggleable())[2].assertIsOn()
        assertEquals(true, handsFree)
    }

    @Test
    fun `voice picker offers the configured voices`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                VoiceSettingsScreen(
                    state = state(),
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
        }
        compose.onNodeWithText("English voice").performScrollTo().performClick()
        compose.onNodeWithText("Maya — Warm, steady female").assertExists()
        compose.onAllNodesWithText("Same as default").assertCountEquals(2)
    }

    @Test
    fun `preview failures are shown`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                VoiceSettingsScreen(
                    state = state(previewError = "no key"),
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
        }
        compose.onNodeWithText("Could not play the preview: no key").assertExists()
    }
}
