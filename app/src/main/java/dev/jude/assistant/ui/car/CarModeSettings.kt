package dev.jude.assistant.ui.car

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.jude.assistant.voice.VoiceSettings
import javax.inject.Inject

/**
 * Remembers the spoken-replies setting car mode forces on, so leaving restores the user's choice.
 *
 * The previous value lives in its own store rather than in the ViewModel, so a process death while
 * car mode is open still restores the setting. [leave] runs on every screen pause; [releaseStaleBorrow]
 * runs once at process start, because a cold start can never be a live car-mode screen. Only the
 * first [enter] records a value: a recomposition or a second resume must not remember the on state
 * as the user's choice.
 */
internal class CarModeSettings @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    fun enter() {
        val store = prefs()
        if (store.getBoolean(KEY_ACTIVE, false)) return
        val previous = VoiceSettings.spokenReplies(context)
        store.edit {
            putBoolean(KEY_ACTIVE, true)
            putBoolean(KEY_PREVIOUS, previous)
        }
        if (!previous) VoiceSettings.setSpokenReplies(context, true)
    }

    /** Puts the user's choice back; called when the screen pauses or finishes. */
    fun leave() {
        val store = prefs()
        if (!store.getBoolean(KEY_ACTIVE, false)) return
        VoiceSettings.setSpokenReplies(context, store.getBoolean(KEY_PREVIOUS, true))
        store.edit {
            remove(KEY_ACTIVE)
            remove(KEY_PREVIOUS)
        }
    }

    /**
     * Releases a borrow that outlived its screen because the process was killed. A process start
     * cannot have car mode on screen, so restoring here is always correct; if navigation restores
     * the car route, its resume re-enters and records the restored value again.
     */
    fun releaseStaleBorrow() = leave()

    private fun prefs() =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private companion object {
        const val PREFS = "jude_car_mode"
        const val KEY_ACTIVE = "spoken_replies_active"
        const val KEY_PREVIOUS = "spoken_replies_previous"
    }
}
