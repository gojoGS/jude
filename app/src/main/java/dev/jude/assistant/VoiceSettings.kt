package dev.jude.assistant

import android.content.Context

/**
 * Voice and input preferences, stored locally. Reply readback starts on to keep the original
 * voice-first behavior; input options land here as they ship.
 */
object VoiceSettings {

    private const val PREFS = "jude_voice"
    private const val KEY_SPOKEN_REPLIES = "spoken_replies"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun spokenReplies(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SPOKEN_REPLIES, true)

    fun setSpokenReplies(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_SPOKEN_REPLIES, enabled).apply()
    }
}
