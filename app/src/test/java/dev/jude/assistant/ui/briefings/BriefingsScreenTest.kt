package dev.jude.assistant.ui.briefings

import android.content.Context
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import dev.jude.assistant.R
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
class BriefingsScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val row = BriefingRow(
        id = 3,
        name = "Morning brief",
        timeLabel = "07:05",
        daysLabel = "Mon–Fri",
        enabled = true,
        interrupt = true,
        lastRun = null,
    )

    @Test
    fun `loaded briefings show delivery, the row summary, and the add action`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                BriefingsScreen(
                    state = BriefingsUiState(enabled = true, briefings = listOf(row)),
                    onBack = {},
                    callbacks = object : BriefingsCallbacks {},
                )
            }
        }
        compose.onNodeWithText("DELIVERY").assertExists()
        compose.onNodeWithText("SCHEDULED").assertExists()
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Morning brief"))
        compose.onNodeWithText("Morning brief").assertExists()
        compose.onNodeWithText("On · interrupts quiet hours", substring = true).assertExists()
        compose.onNodeWithText("Never run", substring = true).assertExists()
        compose.onNodeWithText("Add briefing").assertExists()
    }

    @Test
    fun `master switch reports its new value`() {
        var reported: Boolean? = null
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                BriefingsScreen(
                    state = BriefingsUiState(enabled = false),
                    onBack = {},
                    callbacks = object : BriefingsCallbacks {
                        override fun setMasterEnabled(enabled: Boolean) {
                            reported = enabled
                        }
                    },
                )
            }
        }
        compose.onAllNodes(isToggleable())[0].performClick()
        assertEquals(true, reported)
    }

    @Test
    fun `an empty list shows the empty state`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                BriefingsScreen(
                    state = BriefingsUiState(),
                    onBack = {},
                    callbacks = object : BriefingsCallbacks {},
                )
            }
        }
        val empty = ApplicationProvider.getApplicationContext<Context>().getString(R.string.briefing_empty)
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(empty))
        compose.onNodeWithText(empty).assertExists()
        compose.onNodeWithText("Add briefing").assertExists()
    }

    @Test
    fun `the editor shows its validation message`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                BriefingsScreen(
                    state = BriefingsUiState(
                        editor = BriefingEditor(
                            name = "Morning",
                            error = BriefingEditorError.TIME_INVALID,
                        ),
                    ),
                    onBack = {},
                    callbacks = object : BriefingsCallbacks {},
                )
            }
        }
        compose.onNodeWithText("Pick a valid time").assertExists()
        compose.onNodeWithText("NAME").assertExists()
    }

    @Test
    fun `delete confirmation names the briefing`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                BriefingsScreen(
                    state = BriefingsUiState(pendingDelete = row),
                    onBack = {},
                    callbacks = object : BriefingsCallbacks {},
                )
            }
        }
        compose.onNodeWithText(
            "\"Morning brief\" will stop running and be removed from this phone.",
        ).assertExists()
    }
}
