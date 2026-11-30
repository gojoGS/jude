package dev.jude.assistant.ui.conversation

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import dev.jude.assistant.conversation.AssistantState
import dev.jude.assistant.theme.JudeTheme as JudeThemeId
import dev.jude.assistant.ui.theme.JudeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class JudeOrbTest {

    @get:Rule
    val compose = createComposeRule()

    @Composable
    private fun TestOrb(
        state: AssistantState = AssistantState.IDLE,
        enabled: Boolean = true,
        onClick: () -> Unit = {},
    ) {
        JudeTheme(JudeThemeId.SEVEN_INCH) {
            JudeOrb(
                state = state,
                level = 0f,
                enabled = enabled,
                onClick = onClick,
                modifier = Modifier.size(112.dp),
            )
        }
    }

    @Test
    fun `renders at the size the caller asks for`() {
        compose.setContent { TestOrb() }

        compose.onNodeWithContentDescription("Talk")
            .assertWidthIsEqualTo(112.dp)
            .assertHeightIsEqualTo(112.dp)
    }

    @Test
    fun `clicking invokes onClick`() {
        var clicks = 0
        compose.setContent { TestOrb(onClick = { clicks++ }) }

        compose.onNodeWithContentDescription("Talk").performClick()

        assertEquals(1, clicks)
    }

    @Test
    fun `disabled orb does not report taps`() {
        var clicks = 0
        compose.setContent { TestOrb(enabled = false, onClick = { clicks++ }) }

        compose.onNodeWithContentDescription("Talk").performTouchInput { click() }

        assertEquals(0, clicks)
    }

    @Test
    fun `idle and listening describe different states`() {
        var state by mutableStateOf(AssistantState.IDLE)
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                JudeOrb(
                    state = state,
                    level = 0f,
                    enabled = true,
                    onClick = {},
                    modifier = Modifier.size(112.dp),
                )
            }
        }

        val idle = stateDescription()
        compose.runOnIdle { state = AssistantState.LISTENING }
        val listening = stateDescription()

        assertTrue(idle.isNotBlank())
        assertTrue(listening.isNotBlank())
        assertNotEquals(idle, listening)
    }

    private fun stateDescription(): String =
        compose.onNodeWithContentDescription("Talk")
            .fetchSemanticsNode()
            .config[SemanticsProperties.StateDescription]
}
