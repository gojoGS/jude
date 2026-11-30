package dev.jude.assistant.ui.mcp

import dev.jude.assistant.backend.McpServerRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test

class McpViewModelTest {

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
    fun `loads servers`() = runTest(dispatcher.scheduler) {
        val gateway = FakeMcpGateway()
        val viewModel = McpViewModel(gateway)

        advanceUntilIdle()

        val ready = viewModel.state.value as McpUiState.Ready
        assertEquals(1, ready.servers.size)
        assertEquals("Home Assistant", ready.servers.first().name)
    }

    @Test
    fun `an unpaired phone keeps the connection instructions`() = runTest(dispatcher.scheduler) {
        val gateway = FakeMcpGateway().apply { paired = false }
        val viewModel = McpViewModel(gateway)

        advanceUntilIdle()

        val ready = viewModel.state.value as McpUiState.Ready
        assertFalse(ready.paired)
    }

    @Test
    fun `a failed list keeps the error for the inline retry`() = runTest(dispatcher.scheduler) {
        val gateway = FakeMcpGateway()
        gateway.listResult = Result.failure(IllegalStateException("laptop offline"))
        val viewModel = McpViewModel(gateway)

        advanceUntilIdle()

        val ready = viewModel.state.value as McpUiState.Ready
        assertEquals("laptop offline", ready.error)
    }

    @Test
    fun `toggling sends the new value to the gateway`() = runTest(dispatcher.scheduler) {
        val gateway = FakeMcpGateway()
        val viewModel = McpViewModel(gateway)
        advanceUntilIdle()
        val server = (viewModel.state.value as McpUiState.Ready).servers.first()

        viewModel.setEnabled(server, false)
        advanceUntilIdle()

        assertEquals(false, gateway.lastEnabled)
        assertEquals(server.id, gateway.lastUpdatedId)
    }

    @Test
    fun `a new form requires a name and url`() = runTest(dispatcher.scheduler) {
        val gateway = FakeMcpGateway()
        val viewModel = McpViewModel(gateway)
        advanceUntilIdle()

        viewModel.addServer()
        viewModel.submitForm()
        advanceUntilIdle()

        val form = (viewModel.state.value as McpUiState.Ready).form
        assertEquals(McpFormError.Required, form?.error)
    }

    @Test
    fun `resume reloads only after the first resume`() = runTest(dispatcher.scheduler) {
        val gateway = FakeMcpGateway()
        val viewModel = McpViewModel(gateway)
        advanceUntilIdle()
        assertEquals(1, gateway.listCalls)

        viewModel.onResume()
        advanceUntilIdle()
        assertEquals(1, gateway.listCalls)

        viewModel.onResume()
        advanceUntilIdle()
        assertEquals(2, gateway.listCalls)
    }

    private class FakeMcpGateway : McpGateway {
        var paired = true
        var listCalls = 0
        var listResult: Result<List<McpServerRow>> = Result.success(
            listOf(
                McpServerRow(
                    id = "mcp-1",
                    name = "Home Assistant",
                    url = "https://home.example/mcp",
                    enabled = true,
                    hasToken = true,
                    connected = true,
                    toolCount = 4,
                ),
            ),
        )
        var lastEnabled: Boolean? = null
        var lastUpdatedId: String? = null

        override fun isPaired(): Boolean = paired

        override suspend fun list(): Result<List<McpServerRow>> {
            listCalls += 1
            return listResult
        }

        override suspend fun add(
            name: String,
            url: String,
            token: String?,
        ): Result<McpServerRow> = Result.failure(IllegalStateException("not used"))

        override suspend fun update(
            id: String,
            name: String?,
            url: String?,
            token: String?,
            enabled: Boolean?,
        ): Result<McpServerRow> {
            lastUpdatedId = id
            lastEnabled = enabled
            val current = listResult.getOrNull()?.first { it.id == id }
                ?: McpServerRow(id, id, "", true, false, false, 0)
            return Result.success(current.copy(enabled = enabled ?: current.enabled))
        }

        override suspend fun delete(id: String): Result<Unit> = Result.success(Unit)

        override suspend fun restart(): Result<String> = Result.success("Restart requested.")
    }
}
