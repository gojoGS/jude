package dev.jude.assistant

import android.content.Context

/**
 * Voice and input preferences, stored locally. Reply readback starts on to keep the original
 * voice-first behavior; input options land here as they ship.
 */
object VoiceSettings {

    private const val PREFS = "jude_voice"
    private const val KEY_SPOKEN_REPLIES = "spoken_replies"
    private const val KEY_AUTO_SEND = "auto_send"
    private const val KEY_VAD_GATE = "vad_gate"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun spokenReplies(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SPOKEN_REPLIES, true)

    fun setSpokenReplies(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_SPOKEN_REPLIES, enabled).apply()
    }

    /** Off keeps push-to-talk: the user taps the orb to send. */
    fun autoSend(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_SEND, false)

    fun setAutoSend(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_SEND, enabled).apply()
    }

    /**
     * On (default): capture stays local until Silero hears speech, so a silent tap never opens a
     * Soniox session. Off: fetch the key and stream immediately; the pre-roll still covers connect.
     */
    fun vadGate(context: Context): Boolean =
        prefs(context).getBoolean(KEY_VAD_GATE, true)

    fun setVadGate(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_VAD_GATE, enabled).apply()
    }
}
