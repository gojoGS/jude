package dev.jude.assistant.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dev.jude.assistant.devices.BridgeState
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
class PermissionsScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private fun state() = PermissionsUiState(
        actionsEnabled = true,
        backgroundEnabled = true,
        bridgeStopped = false,
        bridge = BridgeState(),
        access = AccessState(),
        tools = listOf(
            ToolAccess(
                id = "set_timer",
                label = "Timers",
                description = "Countdowns, with a notification when they finish.",
                enabled = true,
            ),
        ),
        blockedCount = 0,
    )

    @Test
    fun `missing access and empty blocked list are shown`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                PermissionsScreen(
                    state = state(),
                    onBack = {},
                    onToggleActions = {},
                    onToggleBackground = {},
                    onStartBridge = {},
                    onToggleTool = { _, _ -> },
                    onRequestNotifications = {},
                    onRequestDnd = {},
                    onRequestFullScreen = {},
                    onRequestContacts = {},
                    onRequestLocation = {},
                    onRequestCalendarRead = {},
                    onRequestCalendarWrite = {},
                    onRequestSms = {},
                    onBlockedApps = {},
                )
            }
        }
        compose.onNodeWithText("Allow actions").assertExists()
        compose.onNodeWithText("Timers").assertExists()
        compose.onNodeWithText("MISSING · Tap to enable Jude in system notification access.")
            .assertExists()
        compose.onNodeWithText("No apps blocked. Blocked apps cannot be opened by Jude.")
            .performScrollTo()
            .assertExists()
    }

    @Test
    fun `a refused bridge start is shown under the bridge row`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                PermissionsScreen(
                    state = state().copy(
                        bridge = BridgeState(lastStartFailure = "Android blocked the background start"),
                    ),
                    onBack = {},
                    onToggleActions = {},
                    onToggleBackground = {},
                    onStartBridge = {},
                    onToggleTool = { _, _ -> },
                    onRequestNotifications = {},
                    onRequestDnd = {},
                    onRequestFullScreen = {},
                    onRequestContacts = {},
                    onRequestLocation = {},
                    onRequestCalendarRead = {},
                    onRequestCalendarWrite = {},
                    onRequestSms = {},
                    onBlockedApps = {},
                )
            }
        }
        compose.onNodeWithText("Phone bridge").assertExists()
        compose.onNodeWithText("Not running: Android blocked the background start.").assertExists()
    }

    @Test
    fun `a bridge stopped from the notification offers a start`() {
        var started = 0
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                PermissionsScreen(
                    state = state().copy(bridgeStopped = true),
                    onBack = {},
                    onToggleActions = {},
                    onToggleBackground = {},
                    onStartBridge = { started += 1 },
                    onToggleTool = { _, _ -> },
                    onRequestNotifications = {},
                    onRequestDnd = {},
                    onRequestFullScreen = {},
                    onRequestContacts = {},
                    onRequestLocation = {},
                    onRequestCalendarRead = {},
                    onRequestCalendarWrite = {},
                    onRequestSms = {},
                    onBlockedApps = {},
                )
            }
        }
        compose.onNodeWithText("Start phone bridge").assertExists()
        compose.onNodeWithText("Stopped from its notification. Tap to start it again.")
            .assertExists()
        compose.onNodeWithText("Start phone bridge").performScrollTo().performClick()
        assertEquals(1, started)
    }

    @Test
    fun `tool switch reports the capability id`() {
        var toggledId: String? = null
        var toggledValue: Boolean? = null
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                var current by remember { mutableStateOf(state()) }
                PermissionsScreen(
                    state = current,
                    onBack = {},
                    onToggleActions = {},
                    onToggleBackground = {},
                    onStartBridge = {},
                    onToggleTool = { id, enabled ->
                        toggledId = id
                        toggledValue = enabled
                        current = current.copy(
                            tools = current.tools.map {
                                if (it.id == id) it.copy(enabled = enabled) else it
                            },
                        )
                    },
                    onRequestNotifications = {},
                    onRequestDnd = {},
                    onRequestFullScreen = {},
                    onRequestContacts = {},
                    onRequestLocation = {},
                    onRequestCalendarRead = {},
                    onRequestCalendarWrite = {},
                    onRequestSms = {},
                    onBlockedApps = {},
                )
            }
        }
        compose.onNodeWithText("Timers").performScrollTo()
        compose.onAllNodes(isToggleable())[2].performClick()
        assertEquals("set_timer", toggledId)
        assertEquals(false, toggledValue)
    }
}
