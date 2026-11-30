package dev.jude.assistant.ui.components

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
class JudeDialogTest {

    @get:Rule
    val compose = createComposeRule()

    private var confirms = 0
    private var dismisses = 0

    @Test
    fun `confirm and dismiss each fire once`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                JudeDialog(
                    title = "Delete automation?",
                    text = "It will stop running.",
                    confirmLabel = "Delete",
                    onConfirm = { confirms++ },
                    onDismiss = { dismisses++ },
                    dismissLabel = "Cancel",
                    destructive = true,
                )
            }
        }

        compose.onNodeWithText("Delete").performClick()
        compose.onNodeWithText("Cancel").performClick()

        assertEquals(1, confirms)
        assertEquals(1, dismisses)
    }

    @Test
    fun `title and text render`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                JudeDialog(
                    title = "Allow location?",
                    text = "Background location is needed for this trigger.",
                    confirmLabel = "Allow",
                    onConfirm = {},
                    onDismiss = {},
                )
            }
        }

        compose.onNodeWithText("Allow location?").assertExists()
        compose.onNodeWithText("Background location is needed for this trigger.").assertExists()
        compose.onNodeWithText("Allow").assertExists()
    }
}
