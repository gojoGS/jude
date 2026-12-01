package dev.jude.assistant.voice

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The pre-roll flush maps a normal stream end differently from a refused frame. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class VoiceCaptureAttachTest {

    private class RecordingListener : VoiceCapture.Listener {
        val errors = mutableListOf<String>()

        override fun onLevel(level: Float) = Unit

        override fun onSpeechStart() = Unit

        override fun onError(message: String) {
            errors += message
        }
    }

    @Test
    fun `a closed stream stops the pre-roll flush without an error`() {
        val listener = RecordingListener()
        val capture = captureWithSeed(listener)

        try {
            val result = AtomicReference(SendResult.Closed)
            capture.attach { result.getAndSet(SendResult.Sent) }

            assertTrue(listener.errors.isEmpty())
        } finally {
            capture.stop()
        }
    }

    @Test
    fun `a refused pre-roll frame reports a send error`() {
        val listener = RecordingListener()
        val capture = captureWithSeed(listener)

        try {
            val result = AtomicReference(SendResult.Failed)
            capture.attach { result.getAndSet(SendResult.Sent) }

            assertEquals(listOf("Sending audio failed"), listener.errors)
        } finally {
            capture.stop()
        }
    }

    private fun captureWithSeed(listener: VoiceCapture.Listener): VoiceCapture {
        val context: Context = ApplicationProvider.getApplicationContext()
        val capture = VoiceCapture(context, listener)
        assertTrue(capture.start(gateOnSpeech = false, seed = listOf(byteArrayOf(1, 2, 3, 4))))
        return capture
    }
}
