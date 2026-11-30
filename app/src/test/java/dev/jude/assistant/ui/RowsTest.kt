package dev.jude.assistant.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import dev.jude.assistant.theme.JudeTheme as JudeThemeId
import dev.jude.assistant.ui.components.ActionRow
import dev.jude.assistant.ui.components.InfoRow
import dev.jude.assistant.ui.components.SwitchRow
import dev.jude.assistant.ui.components.TextFieldRow
import dev.jude.assistant.ui.theme.JudeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RowsTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `action row invokes its click`() {
        var clicks = 0
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                ActionRow(title = "Connection", subtitle = "Paired", onClick = { clicks++ })
            }
        }
        compose.onNodeWithText("Connection").performClick()
        assertEquals(1, clicks)
    }

    @Test
    fun `switch row toggles and reads back on`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                var checked by remember { mutableStateOf(false) }
                SwitchRow(
                    title = "Spoken replies",
                    subtitle = "Read every answer aloud",
                    checked = checked,
                    onCheckedChange = { checked = it },
                )
            }
        }
        compose.onNode(isToggleable()).performClick()
        compose.onNode(isToggleable()).assertIsOn()
    }

    @Test
    fun `text field row accepts input`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                var host by remember { mutableStateOf("") }
                TextFieldRow(
                    label = "Host",
                    value = host,
                    onValueChange = { host = it },
                    hint = "laptop.local",
                )
            }
        }
        compose.onNode(hasSetTextAction()).performTextInput("jude")
        compose.onNode(hasSetTextAction()).assertTextContains("jude")
    }

    @Test
    fun `info row shows title and subtitle`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                InfoRow(title = "Version", subtitle = "0.1.0")
            }
        }
        compose.onNodeWithText("Version").assertExists()
        compose.onNodeWithText("0.1.0").assertExists()
    }
}
