package dev.jude.assistant.ui

import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.jude.assistant.theme.JudeTheme as JudeThemeId
import dev.jude.assistant.ui.components.JudeScreen
import dev.jude.assistant.ui.theme.JudeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class JudeScreenTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `title and content are displayed`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                JudeScreen(title = "Settings", onBack = null) {
                    Text("Body copy")
                }
            }
        }
        compose.onNodeWithText("Settings").assertExists()
        compose.onNodeWithText("Body copy").assertExists()
    }

    @Test
    fun `back affordance invokes the callback`() {
        var backs = 0
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                JudeScreen(title = "Settings", onBack = { backs++ }) {
                    Text("Body copy")
                }
            }
        }
        compose.onNodeWithContentDescription("Back").performClick()
        assertEquals(1, backs)
    }
}
