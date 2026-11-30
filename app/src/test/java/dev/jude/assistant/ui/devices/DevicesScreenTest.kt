package dev.jude.assistant.ui.devices

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.jude.assistant.devices.DeviceRowView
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
class DevicesScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val noop = {}

    @Test
    fun `loading state shows the loading label`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                DevicesScreen(
                    state = DevicesUiState.Loading,
                    onBack = noop,
                    onRetry = noop,
                    onRequestRotate = noop,
                    onConfirmRotate = noop,
                    onCancelRotate = noop,
                    onOpenConnection = noop,
                )
            }
        }
        compose.onNodeWithText("Loading devices", substring = true, useUnmergedTree = true)
            .assertExists()
    }

    @Test
    fun `ready state renders the loaded rows`() {
        val row = DeviceRowView(
            id = "dev-1",
            name = "Pixel",
            created = "Nov 1, 2026",
            lastSeen = "just now",
            current = true,
            revoked = false,
        )
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                DevicesScreen(
                    state = DevicesUiState.Ready(paired = true, rows = listOf(row)),
                    onBack = noop,
                    onRetry = noop,
                    onRequestRotate = noop,
                    onConfirmRotate = noop,
                    onCancelRotate = noop,
                    onOpenConnection = noop,
                )
            }
        }
        compose.onNodeWithText("Pixel", substring = true).assertExists()
        compose.onNodeWithText("Created Nov 1, 2026", substring = true).assertExists()
    }

    @Test
    fun `failed state shows its message and retries`() {
        var retries = 0
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                DevicesScreen(
                    state = DevicesUiState.Failed("laptop offline"),
                    onBack = noop,
                    onRetry = { retries++ },
                    onRequestRotate = noop,
                    onConfirmRotate = noop,
                    onCancelRotate = noop,
                    onOpenConnection = noop,
                )
            }
        }
        compose.onNodeWithText("laptop offline").assertExists()
        compose.onNodeWithText("Retry").performClick()
        assertEquals(1, retries)
    }
}
