package dev.jude.assistant.ui.devices

import dev.jude.assistant.backend.BackendPairingState
import dev.jude.assistant.devices.PairedDevice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DevicesViewModelTest {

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
    fun `loads rows and marks this phone`() = runTest(dispatcher.scheduler) {
        val gateway = FakeDevicesGateway()
        gateway.listResult = Result.success(
            listOf(
                PairedDevice(
                    id = "dev-1",
                    name = "Pixel",
                    createdAt = "2026-11-01T10:00:00Z",
                    lastSeenAt = "2026-11-30T10:00:00Z",
                ),
            ),
        )
        val viewModel = DevicesViewModel(gateway)

        advanceUntilIdle()

        val ready = viewModel.state.value as DevicesUiState.Ready
        assertTrue(ready.paired)
        assertEquals(1, ready.rows.size)
        assertEquals("Pixel", ready.rows.first().name)
        assertTrue(ready.rows.first().current)
    }

    @Test
    fun `a failed list keeps the admin section reachable`() = runTest(dispatcher.scheduler) {
        val gateway = FakeDevicesGateway()
        gateway.listResult = Result.failure(IllegalStateException("laptop offline"))
        val viewModel = DevicesViewModel(gateway)

        advanceUntilIdle()

        val ready = viewModel.state.value as DevicesUiState.Ready
        assertEquals("laptop offline", ready.error)
        assertTrue(ready.rows.isEmpty())
    }

    @Test
    fun `retry asks the gateway again`() = runTest(dispatcher.scheduler) {
        val gateway = FakeDevicesGateway()
        gateway.listResult = Result.failure(IllegalStateException("offline"))
        val viewModel = DevicesViewModel(gateway)
        advanceUntilIdle()

        gateway.listResult = Result.success(
            listOf(PairedDevice(id = "dev-2", name = "Tablet", createdAt = "")),
        )
        viewModel.retry()
        advanceUntilIdle()

        val ready = viewModel.state.value as DevicesUiState.Ready
        assertEquals(1, ready.rows.size)
        assertEquals("Tablet", ready.rows.first().name)
    }

    @Test
    fun `rotating stores the new pairing and reloads`() = runTest(dispatcher.scheduler) {
        val gateway = FakeDevicesGateway()
        val rotated = BackendPairingState(
            baseUrl = "https://laptop.example:8443",
            deviceId = "dev-9",
            token = "fresh",
            tlsFingerprint = null,
            serverName = "Jude",
            deviceName = "Pixel",
        )
        gateway.rotateResult = Result.success(rotated)
        val viewModel = DevicesViewModel(gateway)
        advanceUntilIdle()

        viewModel.confirmRotate()
        advanceUntilIdle()

        assertNotNull(gateway.saved)
        assertEquals("dev-9", gateway.saved?.deviceId)
        val ready = viewModel.state.value as DevicesUiState.Ready
        assertEquals(DevicesNotice.Rotated, ready.notice)
    }

    @Test
    fun `resume reloads only after the first resume`() = runTest(dispatcher.scheduler) {
        val gateway = FakeDevicesGateway()
        val viewModel = DevicesViewModel(gateway)
        advanceUntilIdle()
        assertEquals(1, gateway.listCalls)

        viewModel.onResume()
        advanceUntilIdle()
        assertEquals(1, gateway.listCalls)

        viewModel.onResume()
        advanceUntilIdle()
        assertEquals(2, gateway.listCalls)
    }

    private class FakeDevicesGateway : DevicesGateway {
        var pairing: DevicesPairing? = DevicesPairing(deviceId = "dev-1", legacy = false)
        var listResult: Result<List<PairedDevice>> = Result.success(emptyList())
        var rotateResult: Result<BackendPairingState> =
            Result.failure(IllegalStateException("not configured"))
        var saved: BackendPairingState? = null
        var listCalls = 0

        override fun pairing(): DevicesPairing? = pairing

        override suspend fun list(): Result<List<PairedDevice>> {
            listCalls += 1
            return listResult
        }

        override suspend fun rotate(): Result<BackendPairingState> = rotateResult

        override fun savePairing(state: BackendPairingState): Boolean {
            saved = state
            return true
        }
    }
}
