package dev.jude.assistant.ui.settings

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dev.jude.assistant.theme.JudeTheme as JudeThemeId
import dev.jude.assistant.ui.navigation.JudeRoute
import dev.jude.assistant.ui.theme.JudeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SettingsHubScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private fun state(
        roleAvailable: Boolean = false,
        roleHeld: Boolean = false,
    ) = SettingsHubState(
        theme = JudeThemeId.PAPER,
        connection = HubConnectionState(
            paired = true,
            serverName = "Jude",
            baseUrl = "https://laptop:8443",
        ),
        devices = HubDevices(
            paired = true,
            loaded = true,
            count = 2,
            lastSeenAt = System.currentTimeMillis() - 60_000L,
        ),
        voice = HubVoiceState(spokenReplies = true, autoSend = false),
        proactive = HubProactiveState(
            briefings = HubBriefings(total = 1, enabledCount = 1, masterEnabled = true),
            automations = HubAutomations(total = 2, enabledCount = 2),
        ),
        integrations = HubSpotify(configured = true, connected = true),
        actions = HubAccess(missing = 0, enabledTools = 3),
        privacy = HubScreen(enabled = true, access = true, askEveryTime = true),
        maintenance = HubMaintenance(
            historyCount = 4,
            notificationRulesCount = 1,
            reliabilityReady = 4,
            roleAvailable = roleAvailable,
            roleHeld = roleHeld,
        ),
    )

    @Test
    fun `every section label is rendered`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                SettingsHubScreen(
                    state = state(),
                    onBack = {},
                    onOpenRoute = {},
                    onOpenScreenAwareness = {},
                    onRequestAssistantRole = {},
                    onOpenDeveloperTests = {},
                    obtainium = ObtainiumActions(openSource = { true }, openReleases = {}),
                )
            }
        }
        listOf(
            "ASSISTANT",
            "APPEARANCE",
            "VOICE & INPUT",
            "PROACTIVE",
            "INTEGRATIONS",
            "ACTIONS",
            "NOTIFICATIONS",
            "PRIVACY",
            "HISTORY",
            "RELIABILITY",
            "DATA",
            "DEVELOPER",
            "APP",
            "ABOUT",
        ).forEach { label ->
            compose.onNodeWithText(label).assertExists()
        }
        compose.onNodeWithText("Jude · https://laptop:8443").assertExists()
        compose.onNodeWithText("Paper & Piano · Cream paper, denim ink, a little gold.")
            .assertExists()
    }

    @Test
    fun `rows route to their destinations`() {
        val opened = mutableListOf<JudeRoute>()
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                SettingsHubScreen(
                    state = state(),
                    onBack = {},
                    onOpenRoute = { opened += it },
                    onOpenScreenAwareness = {},
                    onRequestAssistantRole = {},
                    onOpenDeveloperTests = {},
                    obtainium = ObtainiumActions(openSource = { true }, openReleases = {}),
                )
            }
        }
        val expected = listOf(
            "Model & limits" to JudeRoute.Assistant,
            "Connection" to JudeRoute.Connection,
            "Devices" to JudeRoute.Devices,
            "Theme" to JudeRoute.Appearance,
            "Voice & input" to JudeRoute.Voice,
            "Briefings" to JudeRoute.Briefings,
            "Automations" to JudeRoute.Automations,
            "Integrations" to JudeRoute.Integrations,
            "Tools" to JudeRoute.Mcp,
            "Action permissions" to JudeRoute.Permissions,
            "Notification rules" to JudeRoute.NotificationRules,
            "Action history" to JudeRoute.History,
            "Background reliability" to JudeRoute.Reliability,
            "Diagnostics" to JudeRoute.Diagnostics,
            "Back up & restore" to JudeRoute.Backup,
        )
        expected.forEach { (label, route) ->
            compose.onNodeWithText(label).performScrollTo().performClick()
            assertEquals(route, opened.last())
        }
    }

    @Test
    fun `available assistant role requests the role`() {
        var requests = 0
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                SettingsHubScreen(
                    state = state(roleAvailable = true),
                    onBack = {},
                    onOpenRoute = {},
                    onOpenScreenAwareness = {},
                    onRequestAssistantRole = { requests++ },
                    onOpenDeveloperTests = {},
                    obtainium = ObtainiumActions(openSource = { true }, openReleases = {}),
                )
            }
        }
        compose.onNodeWithText("Make Jude the digital assistant").performClick()
        assertEquals(1, requests)
    }

    @Test
    fun `obtainium row hands the repository to Obtainium`() {
        var opens = 0
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                SettingsHubScreen(
                    state = state(),
                    onBack = {},
                    onOpenRoute = {},
                    onOpenScreenAwareness = {},
                    onRequestAssistantRole = {},
                    onOpenDeveloperTests = {},
                    obtainium = ObtainiumActions(
                        openSource = {
                            opens++
                            true
                        },
                        openReleases = {},
                    ),
                )
            }
        }
        compose.onNodeWithText("Add to Obtainium").performScrollTo().performClick()
        assertEquals(1, opens)
        compose.onNodeWithText("Obtainium is not installed").assertDoesNotExist()
    }

    @Test
    fun `missing Obtainium offers the GitHub releases page`() {
        var releases = 0
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                SettingsHubScreen(
                    state = state(),
                    onBack = {},
                    onOpenRoute = {},
                    onOpenScreenAwareness = {},
                    onRequestAssistantRole = {},
                    onOpenDeveloperTests = {},
                    obtainium = ObtainiumActions(
                        openSource = { false },
                        openReleases = { releases++ },
                    ),
                )
            }
        }
        compose.onNodeWithText("Add to Obtainium").performScrollTo().performClick()
        compose.onNodeWithText("Obtainium is not installed").assertExists()
        compose.onNodeWithText("Open GitHub releases").performClick()
        assertEquals(1, releases)
    }
}
