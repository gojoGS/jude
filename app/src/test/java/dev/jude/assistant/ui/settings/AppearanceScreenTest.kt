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
class AppearanceScreenTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `all five themes are offered and one is in use`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                AppearanceScreen(selected = JudeThemeId.PAPER, onBack = {}, onSelect = {})
            }
        }
        listOf(
            "Paper & Piano",
            "Yellow Submarine",
            "Let It Be",
            "Penny Lane",
            "Seven-Inch",
        ).forEach { label ->
            compose.onNodeWithText(label).assertExists()
        }
        compose.onNodeWithText("IN USE").assertExists()
        compose.onNodeWithText("Bare paper, candlelight, long pauses.").assertExists()
    }

    @Test
    fun `tapping a theme selects it immediately`() {
        var selected: JudeThemeId? = null
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                AppearanceScreen(
                    selected = JudeThemeId.PAPER,
                    onBack = {},
                    onSelect = { selected = it },
                )
            }
        }
        compose.onNodeWithText("Yellow Submarine").performScrollTo().performClick()
        assertEquals(JudeThemeId.SUBMARINE, selected)
    }
}
