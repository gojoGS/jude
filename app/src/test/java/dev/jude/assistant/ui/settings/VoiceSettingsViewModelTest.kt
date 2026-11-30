package dev.jude.assistant.ui.settings

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.jude.assistant.data.SettingsRepository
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

    @get:Rule
    val main = MainDispatcherRule()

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
        val viewModel = VoiceSettingsViewModel(repository, preview)
        viewModel.setAutoSend(true)
        viewModel.setVadGate(false)
        viewModel.setSpokenReplies(false)
        viewModel.selectLanguageVoice("en", "Maya")
        viewModel.setSpeed(1.2f)

        assertTrue(repository.autoSend())
        assertEquals(false, repository.vadGate())
        assertEquals(false, repository.spokenReplies())
        assertEquals("Maya", repository.voiceFor("en"))
        assertEquals(1.2f, repository.speed(), 0f)
    }

    @Test
    fun `preview uses the requested language`() {
        val viewModel = VoiceSettingsViewModel(repository, preview)
        viewModel.previewLanguage("hu")
        assertEquals("hu", preview.language)
    }
}
