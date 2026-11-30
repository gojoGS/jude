package dev.jude.assistant.ui.settings

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.jude.assistant.backend.BackendUrlProblem
import dev.jude.assistant.data.SettingsRepository
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BackendViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private lateinit var context: Context
    private lateinit var repository: SettingsRepository

    private class FakeProber(var reachable: Boolean) : BackendProber {
        override fun probe(url: String, token: String, callback: (Boolean) -> Unit) {
            callback(reachable)
        }
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("jude_backend", Context.MODE_PRIVATE)
            .edit().clear().commit()
        repository = SettingsRepository(context)
    }

    @Test
    fun `missing token and malformed url are reported`() {
        val viewModel = BackendViewModel(repository, FakeProber(false))
        viewModel.setUrl("https://laptop:8443")
        viewModel.setToken("")
        viewModel.save()
        assertEquals(BackendNotice.MissingToken, viewModel.state.value.notice)

        viewModel.setUrl("not a url")
        viewModel.setToken("token")
        viewModel.test()
        assertEquals(
            BackendNotice.InvalidUrl(BackendUrlProblem.MALFORMED),
            viewModel.state.value.notice,
        )
    }

    @Test
    fun `test reports reachability and save clears with blank values`() {
        val viewModel = BackendViewModel(repository, FakeProber(true))
        viewModel.setUrl("https://laptop:8443")
        viewModel.setToken("token")
        viewModel.test()
        assertEquals(BackendNotice.TestOk, viewModel.state.value.notice)

        viewModel.setUrl("")
        viewModel.setToken("")
        viewModel.save()
        assertEquals(BackendNotice.Saved, viewModel.state.value.notice)
    }
}
