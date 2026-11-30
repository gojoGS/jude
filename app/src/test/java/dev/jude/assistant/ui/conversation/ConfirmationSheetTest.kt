package dev.jude.assistant.ui.conversation

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import dev.jude.assistant.actions.ConfirmationRequest
import dev.jude.assistant.conversation.DetailFact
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
class ConfirmationSheetTest {

    @get:Rule
    val compose = createComposeRule()

    private val request = ConfirmationRequest(
        title = "Call Mom",
        summary = "The phone will dial this number.",
        kind = "phone",
        fields = listOf(DetailFact("Number", "+1 555 0100")),
        note = "This uses carrier minutes.",
        allowLabel = "Call",
    )

    private fun show(
        onResult: (Boolean) -> Unit = {},
        onDismiss: () -> Unit = {},
    ) {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                ConfirmationSheet(request = request, onResult = onResult, onDismiss = onDismiss)
            }
        }
    }

    @Test
    fun `renders every field of the request`() {
        show()

        listOf(
            "PHONE",
            "Call Mom",
            "The phone will dial this number.",
            "NUMBER",
            "+1 555 0100",
            "This uses carrier minutes.",
            "Call",
            "Cancel",
        ).forEach { text ->
            compose.onNodeWithText(text).assertExists()
        }
    }

    @Test
    fun `allow delivers one true result`() {
        val results = mutableListOf<Boolean>()
        var dismisses = 0
        show(onResult = { results += it }, onDismiss = { dismisses++ })

        compose.onNodeWithText("Call").performClick()
        compose.waitForIdle()

        assertEquals(listOf(true), results)
        assertEquals(0, dismisses)
    }

    @Test
    fun `cancel delivers one false result`() {
        val results = mutableListOf<Boolean>()
        var dismisses = 0
        show(onResult = { results += it }, onDismiss = { dismisses++ })

        compose.onNodeWithText("Cancel").performClick()
        compose.waitForIdle()

        assertEquals(listOf(false), results)
        assertEquals(0, dismisses)
    }

    @Test
    fun `tapping the scrim dismisses without a choice`() {
        val results = mutableListOf<Boolean>()
        var dismisses = 0
        show(onResult = { results += it }, onDismiss = { dismisses++ })

        // Above the sheet's top edge, inside the dialog window: that is the scrim. The offset is
        // computed from the title's root position so it lands near the top of the screen.
        val titleTop = compose.onNodeWithText("Call Mom").fetchSemanticsNode().boundsInRoot.top
        compose.onNodeWithText("Call Mom").performTouchInput {
            click(Offset(centerX, 20f - titleTop))
        }
        compose.waitForIdle()

        assertTrue(results.isEmpty())
        assertEquals(1, dismisses)
    }
}
