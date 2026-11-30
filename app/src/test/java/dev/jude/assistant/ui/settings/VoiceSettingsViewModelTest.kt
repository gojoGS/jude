package dev.jude.assistant.ui.settings

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.jude.assistant.data.SettingsRepository
import dev.jude.assistant.voice.VoiceSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VoiceSettingsViewModelTest {

    private val dispatcher = UnconfinedTestDispatcher()

    @get:Rule
    val main = MainDispatcherRule(dispatcher)

    private class FakePreview : VoicePreview {
        var language: String? = null
        var stopped = false

        override fun play(language: String, voice: String, speed: Float, onError: (String) -> Unit) {
            this.language = language
        }

        override fun stop() {
            stopped = true
        }
    }

    private lateinit var context: Context
    private lateinit var repository: SettingsRepository
    private lateinit var preview: FakePreview

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("jude_voice", Context.MODE_PRIVATE)
            .edit().clear().commit()
        repository = SettingsRepository(context)
        preview = FakePreview()
    }

    @Test
    fun `every voice setting round-trips through the repository`() {
        val viewModel = VoiceSettingsViewModel(repository, preview, context)
        viewModel.setAutoSend(true)
        viewModel.setVadGate(false)
        viewModel.setSpokenReplies(false)
        viewModel.setContinuousMode(true)
        viewModel.selectLanguageVoice("en", "Maya")
        viewModel.setSpeed(1.2f)

        assertTrue(repository.autoSend())
        assertEquals(false, repository.vadGate())
        assertEquals(false, repository.spokenReplies())
        assertTrue(VoiceSettings.continuousMode(context))
        assertEquals("Maya", repository.voiceFor("en"))
        assertEquals(1.2f, repository.speed(), 0f)
    }

    @Test
    fun `hands-free defaults off and follows the stored value`() {
        assertEquals(false, VoiceSettings.continuousMode(context))
        val viewModel = VoiceSettingsViewModel(repository, preview, context)
        val collection = CoroutineScope(dispatcher).launch { viewModel.state.collect {} }
        assertEquals(false, viewModel.state.value.continuousMode)

        viewModel.setContinuousMode(true)

        assertTrue(viewModel.state.value.continuousMode)
        assertEquals(true, VoiceSettings.continuousMode(context))
        collection.cancel()
    }

    @Test
    fun `preview uses the requested language`() {
        val viewModel = VoiceSettingsViewModel(repository, preview, context)
        viewModel.previewLanguage("hu")
        assertEquals("hu", preview.language)
    }
}
