package dev.jude.assistant.ui.automations

import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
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
class AutomationsScreenTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `the list renders a row and toggles its switch`() {
        var toggled: Pair<Long, Boolean>? = null
        val row = AutomationRow(
            id = 1L,
            title = "Morning",
            summary = "Every day at 07:00 → Notify \"Wake\"",
            lastRun = "Ran · yesterday 07:00",
            enabled = true,
        )
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                AutomationsScreen(
                    state = AutomationsUiState(rows = listOf(row)),
                    actions = actions(onToggle = { id, enabled -> toggled = id to enabled }),
                )
            }
        }

        compose.onNodeWithText("Morning").assertExists()
        compose.onNodeWithText("Every day at 07:00 → Notify \"Wake\"").assertExists()
        compose.onNodeWithText("Ran · yesterday 07:00").assertExists()

        compose.onNodeWithTag("automation_switch_1").performClick()

        assertEquals(1L, toggled?.first)
        assertEquals(false, toggled?.second)
    }

    @Test
    fun `a closed capability shows no warning row`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                AutomationsScreen(
                    state = AutomationsUiState(),
                    actions = actions(),
                )
            }
        }

        compose.onNodeWithText("Notifications are off", substring = true).assertDoesNotExist()
    }

    @Test
    fun `a closed capability warning appears only when its condition is true`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                AutomationsScreen(
                    state = AutomationsUiState(
                        warnings = listOf(AutomationWarning.NOTIFICATIONS_OFF),
                    ),
                    actions = actions(),
                )
            }
        }

        compose.onNodeWithText("Notifications are off", substring = true).assertExists()
    }

    @Test
    fun `the geofence editor shows its coordinate fields`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                AutomationsScreen(
                    state = AutomationsUiState(
                        editor = AutomationDraft(
                            title = "Gym",
                            triggerKind = TriggerKind.GEOFENCE,
                            latitude = "52.5200",
                            longitude = "13.4050",
                            radius = "200",
                        ),
                        capabilities = AutomationsCapabilities(),
                    ),
                    actions = actions(),
                )
            }
        }

        compose.onNodeWithTag("automation_editor")
            .performScrollToNode(hasText("Latitude"))
        compose.onNodeWithText("Latitude").assertExists()
        compose.onNodeWithTag("automation_editor")
            .performScrollToNode(hasText("Longitude"))
        compose.onNodeWithText("Longitude").assertExists()
        compose.onNodeWithTag("automation_editor")
            .performScrollToNode(hasText("Radius in meters"))
        compose.onNodeWithText("Radius in meters").assertExists()
    }

    @Test
    fun `a time editor shows the repeat and clock fields`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                AutomationsScreen(
                    state = AutomationsUiState(
                        editor = AutomationDraft(title = "Morning"),
                    ),
                    actions = actions(),
                )
            }
        }

        compose.onNodeWithText("Repeat").assertExists()
        compose.onNodeWithText("07:00").assertExists()
    }

    @Test
    fun `the editor surfaces a validation error`() {
        val message = "A notification trigger needs the app's package name, e.g. com.bank.app."
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                AutomationsScreen(
                    state = AutomationsUiState(
                        editor = AutomationDraft(
                            title = "Night",
                            triggerKind = TriggerKind.NOTIFICATION,
                            error = AutomationEditorError.Validation(message),
                        ),
                    ),
                    actions = actions(),
                )
            }
        }

        compose.onNodeWithText(message).assertExists()
    }

    private fun actions(
        onToggle: (Long, Boolean) -> Unit = { _, _ -> },
    ): AutomationsActions = AutomationsActions(
        onBack = {},
        onAdd = {},
        onOpen = {},
        onToggle = onToggle,
        onDismissNotice = {},
        editor = AutomationEditorActions(
            onChange = {},
            onSave = {},
            onCancel = {},
            onDelete = {},
            onRunNow = {},
            onRequestLocation = {},
        ),
    )
}
