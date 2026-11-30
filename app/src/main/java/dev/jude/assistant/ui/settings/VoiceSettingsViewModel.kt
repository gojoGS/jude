package dev.jude.assistant.ui.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.jude.assistant.data.SettingsRepository
import dev.jude.assistant.voice.VoiceProfile
import dev.jude.assistant.voice.VoiceSettings
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class VoiceSettingsUiState(
    val autoSend: Boolean,
    val vadGate: Boolean,
    val spokenReplies: Boolean,
    val continuousMode: Boolean,
    val defaultVoice: String,
    val englishVoice: String?,
    val hungarianVoice: String?,
    val speed: Float,
    val voices: List<VoiceProfile.Voice>,
    val previewError: String?,
)

private data class VoiceCore(
    val autoSend: Boolean,
    val vadGate: Boolean,
    val spokenReplies: Boolean,
    val defaultVoice: String,
    val englishVoice: String?,
    val hungarianVoice: String?,
    val speed: Float,
)

@HiltViewModel
class VoiceSettingsViewModel @Inject constructor(
    private val repository: SettingsRepository,
    private val preview: VoicePreview,
    @ApplicationContext private val context: Context,
) : ViewModel() {

    private val previewError = MutableStateFlow<String?>(null)

    /** Hands-free has no repository flow yet; this screen is the only writer, so it keeps the value. */
    private val continuousMode = MutableStateFlow(VoiceSettings.continuousMode(context))

    private val core = combine(
        repository.observeAutoSend(),
        repository.observeVadGate(),
        repository.observeSpokenReplies(),
        repository.observeDefaultVoice(),
        repository.observeSpeed(),
    ) { autoSend, vadGate, spokenReplies, defaultVoice, speed ->
        VoiceCore(
            autoSend = autoSend,
            vadGate = vadGate,
            spokenReplies = spokenReplies,
            defaultVoice = defaultVoice,
            englishVoice = repository.languageVoice("en"),
            hungarianVoice = repository.languageVoice("hu"),
            speed = speed,
        )
    }

    val state: StateFlow<VoiceSettingsUiState> =
        combine(core, previewError, continuousMode) { settings, error, handsFree ->
            settings.toUi(error, handsFree)
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = VoiceCore(
                autoSend = repository.autoSend(),
                vadGate = repository.vadGate(),
                spokenReplies = repository.spokenReplies(),
                defaultVoice = repository.defaultVoice(),
                englishVoice = repository.languageVoice("en"),
                hungarianVoice = repository.languageVoice("hu"),
                speed = repository.speed(),
            ).toUi(null, continuousMode.value),
        )

    fun setAutoSend(enabled: Boolean) {
        viewModelScope.launch { repository.setAutoSend(enabled) }
    }

    fun setVadGate(enabled: Boolean) {
        viewModelScope.launch { repository.setVadGate(enabled) }
    }

    fun setSpokenReplies(enabled: Boolean) {
        viewModelScope.launch { repository.setSpokenReplies(enabled) }
    }

    fun setContinuousMode(enabled: Boolean) {
        VoiceSettings.setContinuousMode(context, enabled)
        continuousMode.value = enabled
    }

    fun selectDefaultVoice(voice: String) {
        viewModelScope.launch { repository.setDefaultVoice(voice) }
    }

    fun selectLanguageVoice(language: String, voice: String?) {
        viewModelScope.launch { repository.setLanguageVoice(language, voice) }
    }

    fun setSpeed(speed: Float) {
        viewModelScope.launch { repository.setSpeed(speed) }
    }

    fun previewLanguage(language: String) {
        val current = state.value
        preview.play(language, repository.voiceFor(language), current.speed) { message ->
            previewError.value = message
        }
    }

    fun clearPreviewError() {
        previewError.value = null
    }

    override fun onCleared() {
        preview.stop()
        super.onCleared()
    }

    private fun VoiceCore.toUi(error: String?, handsFree: Boolean) = VoiceSettingsUiState(
        autoSend = autoSend,
        vadGate = vadGate,
        spokenReplies = spokenReplies,
        continuousMode = handsFree,
        defaultVoice = defaultVoice,
        englishVoice = englishVoice,
        hungarianVoice = hungarianVoice,
        speed = speed,
        voices = VoiceProfile.VOICES,
        previewError = error,
    )
}
