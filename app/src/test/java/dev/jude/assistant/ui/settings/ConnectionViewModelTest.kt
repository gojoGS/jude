package dev.jude.assistant.ui.settings

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.jude.assistant.backend.BackendConnection
import dev.jude.assistant.backend.BackendPairingState
import dev.jude.assistant.data.SettingsRepository
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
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

    private lateinit var context: Context
    private lateinit var repository: SettingsRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("jude_backend", Context.MODE_PRIVATE)
            .edit().clear().commit()
        repository = SettingsRepository(context)
    }

    @Test
    fun `a failed pairing becomes a user facing notice`() {
        val viewModel = ConnectionViewModel(context, repository, FailingApi())
        val job = CoroutineScope(Dispatchers.Unconfined).launch { viewModel.state.collect() }

        viewModel.pair("100.64.0.5:8787", "CODE1234", "Pixel")

        assertTrue(viewModel.state.value.notice is ConnectionNotice.PairFailed)
        job.cancel()
    }
}
