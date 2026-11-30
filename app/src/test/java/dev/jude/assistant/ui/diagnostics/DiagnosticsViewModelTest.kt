package dev.jude.assistant.ui.diagnostics

import dev.jude.assistant.backend.AssistantSettings
import dev.jude.assistant.backend.McpCatalogEntryRow
import dev.jude.assistant.backend.McpCatalogRow
import dev.jude.assistant.backend.ModelSelection
import dev.jude.assistant.diagnostics.DiagnosticLine
import dev.jude.assistant.diagnostics.HealthProbe
import dev.jude.assistant.diagnostics.HealthSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test

class DiagnosticsViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `loads the snapshot, health, and backend settings`() = runTest(dispatcher.scheduler) {
        val viewModel = DiagnosticsViewModel(FakeDiagnosticsGateway())

        advanceUntilIdle()

        val ready = viewModel.state.value as DiagnosticsUiState.Ready
        assertEquals("Jude", ready.snapshot.serverName)
        assertNotNull(ready.health)
        assertEquals("gpt-5", ready.model)
        assertEquals(12, ready.steps)
        assertEquals(3, ready.catalog?.totalTools)
    }

    @Test
    fun `a failed health probe leaves the rest of the screen`() = runTest(dispatcher.scheduler) {
        val gateway = FakeDiagnosticsGateway()
        gateway.healthResult = Result.failure(IllegalStateException("backend HTTP 503"))
        val viewModel = DiagnosticsViewModel(gateway)

        advanceUntilIdle()

        val ready = viewModel.state.value as DiagnosticsUiState.Ready
        assertEquals("backend HTTP 503", ready.healthError)
        assertEquals(1, ready.snapshot.capabilities.size)
    }

    @Test
    fun `a snapshot failure becomes the failed state`() = runTest(dispatcher.scheduler) {
        val gateway = FakeDiagnosticsGateway()
        gateway.snapshotFailure = IllegalStateException("no preferences")
        val viewModel = DiagnosticsViewModel(gateway)

        advanceUntilIdle()

        val failed = viewModel.state.value as DiagnosticsUiState.Failed
        assertEquals("no preferences", failed.message)
    }

    @Test
    fun `resume reloads only after the first resume`() = runTest(dispatcher.scheduler) {
        val gateway = FakeDiagnosticsGateway()
        val viewModel = DiagnosticsViewModel(gateway)
        advanceUntilIdle()
        assertEquals(1, gateway.snapshotCalls)

        viewModel.onResume()
        advanceUntilIdle()
        assertEquals(1, gateway.snapshotCalls)

        viewModel.onResume()
        advanceUntilIdle()
        assertEquals(2, gateway.snapshotCalls)
    }

    private class FakeDiagnosticsGateway : DiagnosticsGateway {
        var snapshotCalls = 0
        var snapshotFailure: Throwable? = null
        var healthResult: Result<HealthProbe> = Result.success(
            HealthProbe(
                snapshot = HealthSnapshot(
                    ok = true,
                    version = "1.4.2",
                    opencode = true,
                    events = true,
                    tools = true,
                    phone = true,
                    workspace = true,
                ),
                latencyMs = 42L,
            ),
        )

        override suspend fun snapshot(): DiagnosticsSnapshot {
            snapshotCalls += 1
            snapshotFailure?.let { throw it }
            return DiagnosticsSnapshot(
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
        }

        override suspend fun health(): Result<HealthProbe> = healthResult

        override suspend fun settings(): Result<AssistantSettings> = Result.success(
            AssistantSettings(
                model = null,
                effectiveModel = ModelSelection("opencode-go", "gpt-5"),
                steps = 12,
                instructions = "",
                models = emptyList(),
            ),
        )

        override suspend fun mcpCatalog(): Result<McpCatalogRow> = Result.success(
            McpCatalogRow(
                servers = listOf(
                    McpCatalogEntryRow(
                        name = "phone",
                        connected = true,
                        builtIn = true,
                        toolCount = 3,
                        toolNames = listOf("set_alarm", "set_timer", "torch_on"),
                        toolsKnown = true,
                    ),
                ),
                totalTools = 3,
            ),
        )
    }
}
