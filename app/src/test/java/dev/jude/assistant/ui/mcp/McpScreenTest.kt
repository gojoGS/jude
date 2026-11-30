package dev.jude.assistant.ui.mcp

import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.jude.assistant.backend.McpServerRow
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
class McpScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val server = McpServerRow(
        id = "mcp-1",
        name = "Home Assistant",
        url = "https://home.example/mcp",
        enabled = true,
        hasToken = true,
        connected = true,
        toolCount = 4,
        toolNames = listOf("light_on", "light_off", "scene_apply", "climate_set"),
        toolsKnown = true,
    )

    @Test
    fun `loading state shows the loading label`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                McpScreen(state = McpUiState.Loading, onBack = {}, actions = McpActions())
            }
        }
        compose.onNodeWithText("Loading servers", substring = true, useUnmergedTree = true)
            .assertExists()
    }

    @Test
    fun `ready state renders each server and its state`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                McpScreen(
                    state = McpUiState.Ready(paired = true, servers = listOf(server)),
                    onBack = {},
                    actions = McpActions(),
                )
            }
        }
        compose.onNodeWithText("Home Assistant").assertExists()
        compose.onNodeWithText("4 tools", substring = true).assertExists()
        compose.onNodeWithText("light_on", substring = true).assertExists()
        compose.onNodeWithText("Add server").assertExists()
    }

    @Test
    fun `a connected server without a catalog does not claim zero tools`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                McpScreen(
                    state = McpUiState.Ready(
                        paired = true,
                        servers = listOf(server.copy(toolsKnown = false, toolNames = emptyList())),
                    ),
                    onBack = {},
                    actions = McpActions(),
                )
            }
        }
        compose.onNodeWithText("tool list unavailable", substring = true).assertExists()
    }

    @Test
    fun `the switch reports the new value through the actions`() {
        var toggled: Boolean? = null
        val actions = McpActions(
            setEnabled = { _, enabled -> toggled = enabled },
        )
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                McpScreen(
                    state = McpUiState.Ready(paired = true, servers = listOf(server)),
                    onBack = {},
                    actions = actions,
                )
            }
        }
        compose.onNode(isToggleable()).performClick()
        assertEquals(false, toggled)
    }

    @Test
    fun `failed state shows its message and retries`() {
        var retries = 0
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                McpScreen(
                    state = McpUiState.Failed("laptop offline"),
                    onBack = {},
                    actions = McpActions(retry = { retries++ }),
                )
            }
        }
        compose.onNodeWithText("laptop offline").assertExists()
        compose.onNodeWithText("Retry").performClick()
        assertEquals(1, retries)
    }
}
