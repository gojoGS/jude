package dev.jude.assistant.ui.settings

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.jude.assistant.backend.SpotifyAuth
import dev.jude.assistant.data.SettingsRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class IntegrationsViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private lateinit var context: Context
    private lateinit var repository: SettingsRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("jude_backend", Context.MODE_PRIVATE)
            .edit().clear().commit()
        context.getSharedPreferences("jude_spotify_session", Context.MODE_PRIVATE)
            .edit().clear().commit()
        repository = SettingsRepository(context)
    }

    @Test
    fun `backend summary mirrors the repository and disconnect clears the session`() {
        val viewModel = IntegrationsViewModel(repository, SpotifyIntegration(context))
        assertEquals(repository.connection().url, viewModel.state.value.backendUrl)

        viewModel.disconnectSpotify()

        assertFalse(SpotifyAuth.isConnected(context))
    }
}
