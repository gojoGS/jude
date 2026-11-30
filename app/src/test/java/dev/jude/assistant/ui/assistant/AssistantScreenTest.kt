package dev.jude.assistant.ui.assistant

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dev.jude.assistant.backend.AssistantSettings
import dev.jude.assistant.backend.ModelOption
import dev.jude.assistant.backend.ModelSelection
import dev.jude.assistant.theme.JudeTheme as JudeThemeId
import dev.jude.assistant.ui.theme.JudeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AssistantScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val settings = AssistantSettings(
        model = null,
        effectiveModel = ModelSelection("opencode-go", "gpt-5"),
        steps = 12,
        instructions = "",
        models = listOf(ModelOption("opencode-go", "gpt-5", "GPT Five")),
    )

    @Test
    fun `loading state shows the backend loading line`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                AssistantScreen(
                    state = AssistantUiState.Loading,
                    onBack = {},
                    actions = AssistantActions(),
                )
            }
        }
        compose.onNodeWithText("Loading the model list from OpenCode…", useUnmergedTree = true)
            .assertExists()
    }

    @Test
    fun `ready state shows the model, instruction, and step sections`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                AssistantScreen(
                    state = AssistantUiState.Ready(settings = settings),
                    onBack = {},
                    actions = AssistantActions(),
                )
            }
        }
        compose.onNodeWithText("gpt-5 · opencode-go · from the agent config").assertExists()
        compose.onNodeWithText("GPT Five").assertExists()
        compose.onNodeWithText("12 steps").performScrollTo().assertExists()
        compose.onNodeWithText("STANDING INSTRUCTIONS").performScrollTo().assertExists()
    }

    @Test
    fun `failed state shows its message and retries`() {
        var retries = 0
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                AssistantScreen(
                    state = AssistantUiState.Failed("backend offline"),
                    onBack = {},
                    actions = AssistantActions(retry = { retries++ }),
                )
            }
        }
        compose.onNodeWithText("backend offline").assertExists()
        compose.onNodeWithText("Retry").performClick()
        assertEquals(1, retries)
    }

    @Test
    fun `tapping a model reports it through the actions`() {
        var chosen: ModelOption? = null
        val actions = AssistantActions(selectModel = { chosen = it })
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                AssistantScreen(
                    state = AssistantUiState.Ready(settings = settings),
                    onBack = {},
                    actions = actions,
                )
            }
        }
        compose.onNodeWithText("GPT Five").performClick()
        assertEquals("gpt-5", chosen?.id)
    }
}
