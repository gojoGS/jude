package dev.jude.assistant.ui.settings

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dev.jude.assistant.theme.JudeTheme as JudeThemeId
import dev.jude.assistant.theme.ThemeMode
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
    fun `all three themes are offered and one is in use`() {
        compose.setContent {
            JudeTheme(JudeThemeId.PAPER) {
                AppearanceScreen(selected = JudeThemeId.PAPER, onBack = {}, onSelect = {})
            }
        }
        listOf(
            "Paper & Piano",
            "Yellow Submarine",
            "Penny Lane",
        ).forEach { label ->
            compose.onNodeWithText(label).assertExists()
        }
        compose.onNodeWithText("In use").assertExists()
        compose.onNodeWithText("Let It Be").assertDoesNotExist()
        compose.onNodeWithText("Seven-Inch").assertDoesNotExist()
        listOf("Light", "Dark", "System").forEach { label ->
            compose.onNodeWithText(label).assertExists()
        }
        compose.onNodeWithText("System").assertIsSelected()
    }

    @Test
    fun `tapping a theme selects it immediately`() {
        var selected: JudeThemeId? = null
        compose.setContent {
            JudeTheme(JudeThemeId.PAPER) {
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

    @Test
    fun `tapping a mode selects it`() {
        var selectedMode: ThemeMode? = null
        compose.setContent {
            JudeTheme(JudeThemeId.PAPER) {
                AppearanceScreen(
                    selected = JudeThemeId.PAPER,
                    onBack = {},
                    onSelect = {},
                    mode = ThemeMode.SYSTEM,
                    onSelectMode = { selectedMode = it },
                )
            }
        }
        compose.onNodeWithText("Dark").performClick()
        assertEquals(ThemeMode.DARK, selectedMode)
    }

    @Test
    fun `the active mode row is marked selected`() {
        compose.setContent {
            JudeTheme(JudeThemeId.PAPER) {
                AppearanceScreen(
                    selected = JudeThemeId.PAPER,
                    onBack = {},
                    onSelect = {},
                    mode = ThemeMode.DARK,
                    onSelectMode = {},
                )
            }
        }
        compose.onNodeWithText("Dark").assertIsSelected()
        compose.onNodeWithText("Light").assertIsNotSelected()
    }
}
