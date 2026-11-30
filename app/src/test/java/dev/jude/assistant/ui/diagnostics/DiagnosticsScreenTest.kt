package dev.jude.assistant.ui.diagnostics

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.jude.assistant.backend.McpCatalogEntryRow
import dev.jude.assistant.backend.McpCatalogRow
import dev.jude.assistant.diagnostics.DiagnosticLine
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
class DiagnosticsScreenTest {

    @get:Rule
    val compose = createComposeRule()

    private val snapshot = DiagnosticsSnapshot(
        serverName = "Jude",
        backendUrl = "https://laptop.example:8443",
        device = "Pixel · dev-1",
        capabilities = listOf(DiagnosticLine("Location", "Granted")),
        reliability = listOf(DiagnosticLine("Battery optimization", "Exempt")),
        selfTest = "No self-test has run.",
        events = emptyList(),
        toolsEnabled = 24,
        toolsTotal = 31,
    )

    @Test
    fun `loading state shows the reading label`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                DiagnosticsScreen(
                    state = DiagnosticsUiState.Loading,
                    onBack = {},
                    onRetry = {},
                    onCopyReport = {},
                )
            }
        }
        compose.onNodeWithText("Reading this phone's diagnostics.", useUnmergedTree = true)
            .assertExists()
    }

    @Test
    fun `ready state renders the snapshot rows`() {
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                DiagnosticsScreen(
                    state = DiagnosticsUiState.Ready(
                        snapshot = snapshot,
                        catalog = McpCatalogRow(
                            servers = listOf(
                                McpCatalogEntryRow(
                                    name = "phone",
                                    connected = true,
                                    builtIn = true,
                                    toolCount = 2,
                                    toolNames = listOf("set_alarm", "set_timer"),
                                    toolsKnown = true,
                                ),
                            ),
                            totalTools = 2,
                        ),
                    ),
                    onBack = {},
                    onRetry = {},
                    onCopyReport = {},
                )
            }
        }
        compose.onNodeWithText("Jude").assertExists()
        compose.onNodeWithText("Location").assertExists()
        compose.onNodeWithText("Granted").assertExists()
        compose.onNodeWithText("24 of 31").assertExists()
        compose.onNodeWithText("MCP TOOLS").assertExists()
        compose.onNodeWithText("2 tools across 1 servers").assertExists()
        compose.onNodeWithText("set_alarm", substring = true).assertExists()
    }

    @Test
    fun `failed state shows its message and retries`() {
        var retries = 0
        compose.setContent {
            JudeTheme(JudeThemeId.SEVEN_INCH) {
                DiagnosticsScreen(
                    state = DiagnosticsUiState.Failed("no preferences"),
                    onBack = {},
                    onRetry = { retries++ },
                    onCopyReport = {},
                )
            }
        }
        compose.onNodeWithText("no preferences").assertExists()
        compose.onNodeWithText("Retry").performClick()
        assertEquals(1, retries)
    }
}
