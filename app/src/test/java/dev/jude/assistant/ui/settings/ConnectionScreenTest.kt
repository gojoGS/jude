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
class ConnectionScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val pairing = PairingInfo(
        serverName = "Jude",
        deviceName = "Pixel",
        baseUrl = "https://laptop:8443",
        tlsFingerprint = "AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99",
        deviceId = "device-1",
    )

    @Test
    fun `unpaired state explains pairing and opens the form`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                ConnectionScreen(
                    state = ConnectionUiState(pairing = null, busy = false, notice = null),
                    onBack = {},
                    onPair = { _, _, _ -> },
                    onTest = {},
                    onRotate = {},
                    onUnpair = {},
                    onTrustCertificate = {},
                    onDismissNotice = {},
                )
            }
        }
        compose.onNodeWithText("Not paired").assertExists()
        compose.onNodeWithText("This phone has no backend token, so voice and conversation sync are off.")
            .assertExists()
        compose.onNodeWithText("Pair with laptop").performScrollTo().performClick()
        compose.onNodeWithText("Laptop host").assertExists()
        compose.onNodeWithText("Pairing code").assertExists()
        compose.onNodeWithText("This phone's name").assertExists()
    }

    @Test
    fun `paired state shows the device and the test action`() {
        var tests = 0
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                ConnectionScreen(
                    state = ConnectionUiState(pairing = pairing, busy = false, notice = null),
                    onBack = {},
                    onPair = { _, _, _ -> },
                    onTest = { tests++ },
                    onRotate = {},
                    onUnpair = {},
                    onTrustCertificate = {},
                    onDismissNotice = {},
                )
            }
        }
        compose.onNodeWithText("Jude").assertExists()
        compose.onNodeWithText("Pixel · https://laptop:8443").assertExists()
        compose.onNodeWithText("TLS certificate pin").assertExists()
        compose.onNodeWithText("Test connection").performScrollTo().performClick()
        assertEquals(1, tests)
    }

    @Test
    fun `transport errors are shown inline`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                ConnectionScreen(
                    state = ConnectionUiState(
                        pairing = pairing,
                        busy = false,
                        notice = ConnectionNotice.TestFailed("Could not reach the laptop."),
                    ),
                    onBack = {},
                    onPair = { _, _, _ -> },
                    onTest = {},
                    onRotate = {},
                    onUnpair = {},
                    onTrustCertificate = {},
                    onDismissNotice = {},
                )
            }
        }
        compose.onNodeWithText("Could not reach the laptop.").assertExists()
    }
}
