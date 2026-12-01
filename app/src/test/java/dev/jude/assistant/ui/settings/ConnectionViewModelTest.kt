package dev.jude.assistant.ui.settings

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.jude.assistant.actions.ActionSettings
import dev.jude.assistant.backend.BackendConnection
import dev.jude.assistant.backend.BackendPairingState
import dev.jude.assistant.data.SettingsRepository
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ConnectionViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private class FailingApi : ConnectionApi {
        override fun pair(
            host: String,
            code: String,
            deviceName: String,
            callback: (Result<BackendPairingState>) -> Unit,
        ) = callback(Result.failure(IOException("offline")))

        override fun test(connection: BackendConnection, callback: (Result<Unit>) -> Unit) =
            callback(Result.failure(IOException("offline")))

        override fun rotate(
            state: BackendPairingState,
            callback: (Result<BackendPairingState>) -> Unit,
        ) = callback(Result.failure(IOException("offline")))

        override fun fetchFingerprint(baseUrl: String, callback: (Result<String>) -> Unit) =
            callback(Result.failure(IOException("offline")))
    }

    private class PairedApi(private val saved: BackendPairingState) : ConnectionApi {
        override fun pair(
            host: String,
            code: String,
            deviceName: String,
            callback: (Result<BackendPairingState>) -> Unit,
        ) = callback(Result.success(saved))

        override fun test(connection: BackendConnection, callback: (Result<Unit>) -> Unit) =
            callback(Result.failure(IOException("offline")))

        override fun rotate(
            state: BackendPairingState,
            callback: (Result<BackendPairingState>) -> Unit,
        ) = callback(Result.failure(IOException("offline")))

        override fun fetchFingerprint(baseUrl: String, callback: (Result<String>) -> Unit) =
            callback(Result.failure(IOException("offline")))
    }

    private lateinit var context: Context
    private lateinit var repository: SettingsRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("jude_backend", Context.MODE_PRIVATE)
            .edit().clear().commit()
        context.getSharedPreferences("jude_actions", Context.MODE_PRIVATE)
            .edit().clear().commit()
        repository = SettingsRepository(context)
    }

    @Test
    fun `a failed pairing becomes a user facing notice`() {
        val viewModel = ConnectionViewModel(context, repository, FailingApi())
        val job = CoroutineScope(Dispatchers.Unconfined).launch { viewModel.state.collect() }

        viewModel.pair("192.0.2.5:8787", "CODE1234", "Pixel")

        assertTrue(viewModel.state.value.notice is ConnectionNotice.PairFailed)
        job.cancel()
    }

    @Test
    fun `a completed pairing clears the stop from the old notification`() {
        ActionSettings.setBridgeStopped(context, true)
        val saved = BackendPairingState(
            baseUrl = "http://192.0.2.5:8787",
            deviceId = "device-1",
            token = "token-1",
            tlsFingerprint = null,
            serverName = "Jude",
            deviceName = "Pixel",
        )
        val viewModel = ConnectionViewModel(context, repository, PairedApi(saved))

        viewModel.pair("192.0.2.5:8787", "CODE1234", "Pixel")

        assertFalse(ActionSettings.bridgeStopped(context))
    }

    @Test
    fun `unpairing clears the stop so the next pairing can start the bridge`() {
        ActionSettings.setBridgeStopped(context, true)
        val viewModel = ConnectionViewModel(context, repository, FailingApi())

        viewModel.unpair()

        assertFalse(ActionSettings.bridgeStopped(context))
    }
}
