package dev.jude.assistant.ui.settings

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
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
class ActionHistoryScreenTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `empty history explains what will appear`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                ActionHistoryScreen(
                    state = HistoryUiState(emptyList()),
                    onBack = {},
                    onClear = {},
                )
            }
        }
        compose.onNodeWithText("No actions yet.").assertExists()
        compose.onNodeWithText(
            "Timers, alarms, flashlight, and other phone actions will appear here after Jude runs them.",
        ).assertExists()
    }

    @Test
    fun `entries show their outcome and clear asks first`() {
        var clears = 0
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                ActionHistoryScreen(
                    state = HistoryUiState(
                        listOf(
                            HistoryItem("Timer", 1L, true, ""),
                            HistoryItem("Flashlight", 2L, false, "Needs permission"),
                        ),
                    ),
                    onBack = {},
                    onClear = { clears++ },
                )
            }
        }
        compose.onNodeWithText("Timer").assertExists()
        compose.onNodeWithText("Completed").assertExists()
        compose.onNodeWithText("Needs permission").assertExists()
        compose.onNodeWithText("Clear action history").performScrollTo().performClick()
        compose.onNodeWithText("Clear action history?").assertExists()
        compose.onNodeWithText("Clear").performClick()
        assertEquals(1, clears)
    }
}
