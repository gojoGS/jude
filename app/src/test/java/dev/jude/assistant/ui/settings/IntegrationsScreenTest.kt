package dev.jude.assistant.ui.settings

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dev.jude.assistant.backend.BackendSource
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
class IntegrationsScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private fun state(
        configured: Boolean = true,
        connected: Boolean = false,
    ) = IntegrationsUiState(
        spotifyConfigured = configured,
        spotifyConnected = connected,
        backendUrl = "https://laptop:8443",
        backendSource = BackendSource.DEFAULT,
        backendConfigured = true,
    )

    @Test
    fun `configured spotify offers connect and the dialog explains it`() {
        var connects = 0
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                IntegrationsScreen(
                    state = state(),
                    onBack = {},
                    onOpenBackend = {},
                    onConnectSpotify = { connects++ },
                    onDisconnectSpotify = {},
                )
            }
        }
        compose.onNodeWithText("Connect Spotify").performScrollTo().performClick()
        assertEquals(1, connects)
        compose.onNodeWithText("Spotify").performScrollTo().performClick()
        compose.onNodeWithText("The client ID is configured.", substring = true).assertExists()
    }

    @Test
    fun `unconfigured spotify shows setup steps`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                IntegrationsScreen(
                    state = state(configured = false),
                    onBack = {},
                    onOpenBackend = {},
                    onConnectSpotify = {},
                    onDisconnectSpotify = {},
                )
            }
        }
        compose.onNodeWithText(
            "NOT CONFIGURED · No spotify.clientId in local.properties. Tap for setup steps.",
        ).assertExists()
        compose.onNodeWithText("To connect Spotify:", substring = true).assertExists()
    }

    @Test
    fun `connected spotify offers disconnect`() {
        var disconnects = 0
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                IntegrationsScreen(
                    state = state(connected = true),
                    onBack = {},
                    onOpenBackend = {},
                    onConnectSpotify = {},
                    onDisconnectSpotify = { disconnects++ },
                )
            }
        }
        compose.onNodeWithText("Disconnect Spotify").performScrollTo().performClick()
        assertEquals(1, disconnects)
        compose.onNodeWithText("DEFAULT · https://laptop:8443").assertExists()
    }

    @Test
    fun `backend row opens the endpoint screen`() {
        var opened = 0
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                IntegrationsScreen(
                    state = state(),
                    onBack = {},
                    onOpenBackend = { opened++ },
                    onConnectSpotify = {},
                    onDisconnectSpotify = {},
                )
            }
        }
        compose.onNodeWithText("Backend connection").performScrollTo().performClick()
        assertEquals(1, opened)
    }
}
