package dev.jude.assistant.voice

import android.content.Context
import androidx.core.content.edit

/**
 * Voice and input preferences, stored locally. Reply readback starts on to keep the original
 * voice-first behavior; input options land here as they ship.
 */
object VoiceSettings {

    private const val PREFS = "jude_voice"
    private const val KEY_SPOKEN_REPLIES = "spoken_replies"
    private const val KEY_AUTO_SEND = "auto_send"
    private const val KEY_VAD_GATE = "vad_gate"
    private const val KEY_CONTINUOUS_MODE = "continuous_mode"
    private const val KEY_VOICE = "voice"
    private const val KEY_SPEED = "speed"
    private const val KEY_VOICE_PREFIX = "voice_"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun spokenReplies(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SPOKEN_REPLIES, true)

    fun setSpokenReplies(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(KEY_SPOKEN_REPLIES, enabled) }
    }

    /** Off keeps push-to-talk: the user taps the orb to send. */
    fun autoSend(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_SEND, false)

    fun setAutoSend(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(KEY_AUTO_SEND, enabled) }
    }

    /**
     * On (default): capture stays local until Silero hears speech, so a silent tap never opens a
     * Soniox session. Off: fetch the key and stream immediately; the pre-roll still covers connect.
     */
    fun vadGate(context: Context): Boolean =
        prefs(context).getBoolean(KEY_VAD_GATE, true)

    fun setVadGate(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(KEY_VAD_GATE, enabled) }
    }

    /**
     * Off (default): one tap per turn. On: after a spoken reply the mic reopens by itself so the
     * user can ask a follow-up without tapping, and speaking over the reply interrupts it.
     */
    fun continuousMode(context: Context): Boolean =
        prefs(context).getBoolean(KEY_CONTINUOUS_MODE, false)

    fun setContinuousMode(context: Context, enabled: Boolean) {
        prefs(context).edit { putBoolean(KEY_CONTINUOUS_MODE, enabled) }
    }

    /** Default voice used for every language without an explicit override. */
    fun defaultVoice(context: Context): String {
        val stored = prefs(context).getString(KEY_VOICE, VoiceProfile.DEFAULT_VOICE)
        return stored?.takeIf { VoiceProfile.known(it) } ?: VoiceProfile.DEFAULT_VOICE
    }

    fun setDefaultVoice(context: Context, voice: String) {
        val safe = voice.takeIf { VoiceProfile.known(it) } ?: VoiceProfile.DEFAULT_VOICE
        prefs(context).edit { putString(KEY_VOICE, safe) }
    }

    /** Null means "same as the default voice" for this language. */
    fun languageVoice(context: Context, language: String): String? {
        val stored = prefs(context).getString(KEY_VOICE_PREFIX + code(language), null)
        return stored?.takeIf { VoiceProfile.known(it) }
    }

    fun setLanguageVoice(context: Context, language: String, voice: String?) {
        val key = KEY_VOICE_PREFIX + code(language)
        prefs(context).edit {
            if (voice.isNullOrBlank()) remove(key) else putString(key, voice)
        }
    }

    /** Every stored per-language override, keyed by language code. */
    fun overrideVoices(context: Context): Map<String, String> =
        prefs(context).all.entries.mapNotNull { (key, value) ->
            if (!key.startsWith(KEY_VOICE_PREFIX)) return@mapNotNull null
            val code = key.removePrefix(KEY_VOICE_PREFIX)
            val voice = (value as? String)?.takeIf { VoiceProfile.known(it) }
            if (code.isNotEmpty() && voice != null) code to voice else null
        }.toMap()

    /** The voice to use for a reply in [language], applying an override when one is set. */
    fun voiceFor(context: Context, language: String): String =
        VoiceProfile.resolveVoice(defaultVoice(context), overrideVoices(context), language)

    fun speed(context: Context): Float =
        VoiceProfile.clampSpeed(prefs(context).getFloat(KEY_SPEED, 1f))

    fun setSpeed(context: Context, speed: Float) {
        prefs(context).edit { putFloat(KEY_SPEED, VoiceProfile.clampSpeed(speed)) }
    }

    private fun code(language: String): String =
        language.trim().lowercase().substringBefore('-')
}
