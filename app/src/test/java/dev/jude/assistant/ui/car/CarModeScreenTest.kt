package dev.jude.assistant.ui.car

import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import dev.jude.assistant.theme.JudeTheme as JudeThemeId
import dev.jude.assistant.ui.theme.JudeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CarModeScreenTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `a listening turn shows one status word and both targets`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                CarModeScreen(
                    phase = CarPhase.LISTENING,
                    action = CarAction.STOP,
                    onPrimary = {},
                    onSilence = {},
                    onExit = {},
                )
            }
        }
        compose.onNodeWithText("Listening").assertIsDisplayed()
        compose.onNodeWithText("Stop").assertIsDisplayed()
        compose.onNodeWithText("Silence").assertIsDisplayed()
        compose.onNodeWithText("Exit").assertIsDisplayed()
    }

    @Test
    fun `an idle turn offers talk`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                CarModeScreen(
                    phase = CarPhase.IDLE,
                    action = CarAction.TALK,
                    onPrimary = {},
                    onSilence = {},
                    onExit = {},
                )
            }
        }
        compose.onNodeWithText("Idle").assertIsDisplayed()
        compose.onNodeWithText("Talk").assertIsDisplayed()
    }

    @Test
    fun `an error is a single word`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                CarModeScreen(
                    phase = CarPhase.ERROR,
                    action = CarAction.TALK,
                    onPrimary = {},
                    onSilence = {},
                    onExit = {},
                )
            }
        }
        compose.onNodeWithText("Error").assertIsDisplayed()
    }

    @Test
    fun `each target invokes only its own callback`() {
        val calls = mutableListOf<String>()
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                CarModeScreen(
                    phase = CarPhase.IDLE,
                    action = CarAction.TALK,
                    onPrimary = { calls += "primary" },
                    onSilence = { calls += "silence" },
                    onExit = { calls += "exit" },
                )
            }
        }
        compose.onNodeWithText("Talk").performClick()
        compose.onNodeWithText("Silence").performClick()
        compose.onNodeWithText("Exit").performClick()
        assertEquals(listOf("primary", "silence", "exit"), calls)
    }

    @Test
    fun `the primary target is at least a 96 dp thumb target`() {
        var density = 0f
        compose.setContent {
            density = LocalDensity.current.density
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                CarModeScreen(
                    phase = CarPhase.IDLE,
                    action = CarAction.TALK,
                    onPrimary = {},
                    onSilence = {},
                    onExit = {},
                )
            }
        }
        val target = compose.onNodeWithText("Talk").fetchSemanticsNode().boundsInRoot
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        assertTrue(target.height >= 96f * density)
        assertTrue(target.width > root.width / 2f)
    }
}
