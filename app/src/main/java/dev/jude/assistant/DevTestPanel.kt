package dev.jude.assistant

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity

/**
 * Developer voice tests, reachable from Settings with a one-shot intent extra.
 *
 * The panel decides which test runs and when; the screen supplies the audio actions and the
 * speech queue so the words, delays, and dialog stay exactly as before.
 */
internal class DevTestPanel(
    private val activity: AppCompatActivity,
    private val skin: JudeSkin,
    private val callbacks: Callbacks,
) {

    interface Callbacks {
        /** Builds the backend/speech engines before a test starts. */
        fun ensureEngines()

        /** Speaks a test phrase, bypassing the readback setting. */
        fun speak(text: String, language: String)

        /** Starts a loopback capture turn in [language]. */
        fun beginLoopback(language: String)

        fun stopListening()

        fun isListening(): Boolean

        fun playPhrase(text: String, language: String)
    }

    private val handler = Handler(Looper.getMainLooper())

    /** Developer tests reopen once per intent, never again after a rotation. */
    var shown = false
        private set

    fun markShown() {
        shown = true
    }

    fun restore(savedInstanceState: Bundle?) {
        shown = savedInstanceState?.getBoolean(KEY_SHOWN) == true
    }

    fun save(outState: Bundle) {
        outState.putBoolean(KEY_SHOWN, shown)
    }

    /** One-shot extra from Settings; true means the caller should open the dialog. */
    fun consume(source: Intent?): Boolean {
        if (source?.getBooleanExtra(EXTRA_TESTS, false) != true) return false
        source.removeExtra(EXTRA_TESTS)
        return true
    }

    fun open() {
        val options = arrayOf(
            activity.getString(R.string.dev_tests_speak),
            activity.getString(R.string.dev_tests_speak_long),
            activity.getString(R.string.dev_tests_loopback_en),
            activity.getString(R.string.dev_tests_loopback_hu),
        )
        AlertDialog.Builder(activity)
            .setTitle(R.string.settings_developer_tests)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> speakTest("Hello, this is Jude speaking. Can you hear me?", "en")
                    1 -> speakTest(
                        "This is a longer playback test. It has several sentences, so it takes about ten seconds. " +
                            "If the audio stops before the last word, playback is being truncated.",
                        "en",
                    )
                    2 -> runLoopbackTest("Hello Jude, this is a microphone and speech test.", "en")
                    3 -> runLoopbackTest("Szia Jude, ez egy mikrofon és beszédteszt.", "hu")
                }
            }
            .setNegativeButton(R.string.close, null)
            .show()
            .also { skin.applyDialog(it) }
    }

    private fun speakTest(text: String, language: String) {
        callbacks.ensureEngines()
        callbacks.speak(text, language)
    }

    private fun runLoopbackTest(phrase: String, language: String) {
        callbacks.ensureEngines()
        callbacks.beginLoopback(language)
        handler.postDelayed({ callbacks.playPhrase(phrase, language) }, 1500)
        handler.postDelayed({ if (callbacks.isListening()) callbacks.stopListening() }, 7000)
    }

    fun dispose() {
        handler.removeCallbacksAndMessages(null)
    }

    companion object {
        const val EXTRA_TESTS = "dev_tests"
        private const val KEY_SHOWN = "dev_tests_shown"
    }
}
