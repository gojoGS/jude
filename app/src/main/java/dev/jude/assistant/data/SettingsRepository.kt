package dev.jude.assistant.data

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.jude.assistant.actions.ActionSettings
import dev.jude.assistant.backend.AssistantSettings
import dev.jude.assistant.backend.BackendConfig
import dev.jude.assistant.backend.BackendConnection
import dev.jude.assistant.backend.BackendPairingState
import dev.jude.assistant.backend.BackendSaveResult
import dev.jude.assistant.backend.JudeBackend
import dev.jude.assistant.backend.ModelSelection
import dev.jude.assistant.reminders.ReminderSync
import dev.jude.assistant.theme.JudeTheme
import dev.jude.assistant.theme.ThemeMode
import dev.jude.assistant.theme.ThemeStore
import dev.jude.assistant.voice.VoiceSettings
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * The settings the Compose screens read, so they never touch SharedPreferences directly.
 *
 * Every value mirrors the existing store exactly, including its defaults and clamping. Writes go
 * through the same store and then bump one replaying invalidation signal, so every `observe*`
 * flow re-reads the store and only emits when the value actually changed.
 *
 * Assistant model, step limit, and instructions are owned by the backend (see [JudeBackend]),
 * not by a local store, so they are suspend loads and sets rather than a local flow.
 */
@Singleton
class SettingsRepository @Inject constructor(
    @ApplicationContext private val context: Context,
) : ConversationSettings {

    private val backendConfig = BackendConfig(context)

    private val invalidations = MutableSharedFlow<Unit>(
        replay = 1,
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    init {
        // Seed the replay slot so a fresh collector emits the current state before any write.
        invalidations.tryEmit(Unit)
    }

    // ------------------------------------------------------------------ theme

    fun theme(): JudeTheme = ThemeStore.current(context)

    fun observeTheme(): Flow<JudeTheme> = observeStore { theme() }

    suspend fun setTheme(theme: JudeTheme) {
        ThemeStore.set(context, theme)
        invalidate()
    }

    fun themeMode(): ThemeMode = ThemeStore.mode(context)

    fun observeThemeMode(): Flow<ThemeMode> = observeStore { themeMode() }

    suspend fun setThemeMode(mode: ThemeMode) {
        ThemeStore.setMode(context, mode)
        invalidate()
    }

    // ------------------------------------------------------------------ backend

    fun connection(): BackendConnection = backendConfig.connection

    fun pairing(): BackendPairingState? = backendConfig.pairing

    fun isConfigured(): Boolean = backendConfig.isConfigured

    /** Bumped by every save or clear; long-lived screens compare it to drop stale tokens. */
    fun generation(): Int = backendConfig.generation

    fun observeConnection(): Flow<BackendConnection> = observeStore { connection() }

    /** Stores a manual endpoint override; blank URL and token clear it again. */
    suspend fun saveConnection(rawUrl: String, rawToken: String): BackendSaveResult {
        val result = backendConfig.save(rawUrl, rawToken)
        invalidate()
        return result
    }

    /** Stores a completed pairing; false when the Keystore refused to encrypt the token. */
    suspend fun savePairing(pairing: BackendPairingState): Boolean {
        val saved = backendConfig.savePairing(pairing)
        invalidate()
        // A fresh install pairs before it has any local reminders; restore the server copy now.
        if (saved) ReminderSync.sync(context)
        return saved
    }

    suspend fun clearConnection() {
        backendConfig.clear()
        invalidate()
    }

    // ------------------------------------------------------------------ assistant (backend-owned)

    suspend fun assistant(): AssistantSettings = backend { callback -> assistantSettings(callback) }

    /** Null clears the override so the agent's configured model applies again. */
    suspend fun setAssistantModel(model: ModelSelection?): AssistantSettings =
        backend { callback -> setAssistantModel(model, callback) }

    suspend fun setAssistantSteps(steps: Int): AssistantSettings =
        backend { callback -> setAssistantSteps(steps, callback) }

    /** Plain text applied to every turn; an empty string clears it. */
    suspend fun setAssistantInstructions(text: String): AssistantSettings =
        backend { callback -> setAssistantInstructions(text, callback) }

    // ------------------------------------------------------------------ voice

    fun spokenReplies(): Boolean = VoiceSettings.spokenReplies(context)

    fun observeSpokenReplies(): Flow<Boolean> = observeStore { spokenReplies() }

    suspend fun setSpokenReplies(enabled: Boolean) {
        VoiceSettings.setSpokenReplies(context, enabled)
        invalidate()
    }

    override fun autoSend(): Boolean = VoiceSettings.autoSend(context)

    fun observeAutoSend(): Flow<Boolean> = observeStore { autoSend() }

    suspend fun setAutoSend(enabled: Boolean) {
        VoiceSettings.setAutoSend(context, enabled)
        invalidate()
    }

    /** Stays local until speech is heard, so a silent tap never opens a Soniox session. */
    fun vadGate(): Boolean = VoiceSettings.vadGate(context)

    fun observeVadGate(): Flow<Boolean> = observeStore { vadGate() }

    suspend fun setVadGate(enabled: Boolean) {
        VoiceSettings.setVadGate(context, enabled)
        invalidate()
    }

    fun defaultVoice(): String = VoiceSettings.defaultVoice(context)

    fun observeDefaultVoice(): Flow<String> = observeStore { defaultVoice() }

    suspend fun setDefaultVoice(voice: String) {
        VoiceSettings.setDefaultVoice(context, voice)
        invalidate()
    }

    /** Null means "same as the default voice" for this language. */
    fun languageVoice(language: String): String? = VoiceSettings.languageVoice(context, language)

    suspend fun setLanguageVoice(language: String, voice: String?) {
        VoiceSettings.setLanguageVoice(context, language, voice)
        invalidate()
    }

    fun voiceFor(language: String): String = VoiceSettings.voiceFor(context, language)

    fun speed(): Float = VoiceSettings.speed(context)

    fun observeSpeed(): Flow<Float> = observeStore { speed() }

    suspend fun setSpeed(speed: Float) {
        VoiceSettings.setSpeed(context, speed)
        invalidate()
    }

    // ------------------------------------------------------------------ actions

    fun actionsEnabled(): Boolean = ActionSettings.actionsEnabled(context)

    fun observeActionsEnabled(): Flow<Boolean> = observeStore { actionsEnabled() }

    suspend fun setActionsEnabled(enabled: Boolean) {
        ActionSettings.setActionsEnabled(context, enabled)
        invalidate()
    }

    fun backgroundEnabled(): Boolean = ActionSettings.backgroundEnabled(context)

    fun observeBackgroundEnabled(): Flow<Boolean> = observeStore { backgroundEnabled() }

    suspend fun setBackgroundEnabled(enabled: Boolean) {
        ActionSettings.setBackgroundEnabled(context, enabled)
        invalidate()
    }

    // ------------------------------------------------------------------ internals

    private fun <T> observeStore(read: () -> T): Flow<T> =
        invalidations.map { read() }.distinctUntilChanged()

    private fun invalidate() {
        invalidations.tryEmit(Unit)
    }

    private suspend fun <T> backend(
        call: JudeBackend.(callback: (Result<T>) -> Unit) -> Unit,
    ): T = suspendCancellableCoroutine { continuation ->
        JudeBackend(connection()).call { result ->
            if (continuation.isActive) continuation.resumeWith(result)
        }
    }
}
