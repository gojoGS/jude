package dev.jude.assistant.ui

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import dev.jude.assistant.theme.JudeTheme as JudeThemeId
import dev.jude.assistant.ui.components.JudeChip
import dev.jude.assistant.ui.theme.JudeTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ChipTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `ok and failed chips render their text and stay distinguishable`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                JudeChip(text = "Opened the camera", ok = true)
                JudeChip(text = "Could not open the camera", ok = false)
            }
        }
        compose.onNodeWithTag("jude_chip_ok").assertExists()
        compose.onNodeWithTag("jude_chip_fail").assertExists()
        compose.onNodeWithText("Opened the camera").assertExists()
        compose.onNodeWithText("Could not open the camera").assertExists()
    }
}
