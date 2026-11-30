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
class ReliabilityScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private fun state(
        selfTestScheduled: Boolean = false,
    ) = ReliabilityUiState(
        snapshot = ReliabilitySnapshot(
            batteryIgnored = false,
            notificationsEnabled = true,
            exactAlarmsAllowed = false,
            manufacturer = "Xiaomi",
            readyCount = 1,
            selfTest = SelfTestInfo(
                status = ReliabilitySelfTest.NONE,
                scheduledAt = null,
                deliveredAt = null,
            ),
        ),
        selfTestScheduled = selfTestScheduled,
    )

    @Test
    fun `checklist reflects each platform grant`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                ReliabilityScreen(
                    state = state(),
                    onBack = {},
                    onBattery = {},
                    onAutostart = {},
                    onNotifications = {},
                    onExactAlarms = {},
                    onStartSelfTest = {},
                    onConsumeScheduled = {},
                    onConsumeFailure = {},
                )
            }
        }
        compose.onNodeWithText("Battery optimization").assertExists()
        compose.onNodeWithText("Optimized. Tap to request an exemption, or allow unrestricted battery use in app settings.")
            .assertExists()
        compose.onNodeWithText("Autostart").assertExists()
        compose.onNodeWithText("Notifications").assertExists()
        compose.onNodeWithText("Allowed. Reminders can show a notification.").assertExists()
        compose.onNodeWithText("Exact alarms").assertExists()
        compose.onNodeWithText("No self-test has run.").assertExists()
    }

    @Test
    fun `self-test action is wired and the scheduled dialog appears`() {
        var starts = 0
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                ReliabilityScreen(
                    state = state(selfTestScheduled = true),
                    onBack = {},
                    onBattery = {},
                    onAutostart = {},
                    onNotifications = {},
                    onExactAlarms = {},
                    onStartSelfTest = { starts++ },
                    onConsumeScheduled = {},
                    onConsumeFailure = {},
                )
            }
        }
        compose.onNodeWithText("Self-test scheduled").assertExists()
        compose.onNodeWithText("Run self-test").performScrollTo().performClick()
        assertEquals(1, starts)
    }
}
