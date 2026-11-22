package dev.jude.assistant

import android.content.Context
import android.graphics.Color
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.speech.tts.TextToSpeech
import android.util.TypedValue
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale
import kotlin.concurrent.thread

/**
 * Spike target A (session half): is the session actually shown, can it draw UI, hold the
 * microphone while the framework believes it owns the mic, and speak?
 */
class JudeSession(context: Context) : VoiceInteractionSession(context) {

    private var tts: TextToSpeech? = null
    private var recording = false
    private var status: TextView? = null

    override fun onCreate() {
        super.onCreate()
        EventLog.add("VISession.onCreate")
        tts = TextToSpeech(context) { code ->
            EventLog.add("TTS.init status=$code")
            if (code == TextToSpeech.SUCCESS) speak("Jude session active.")
        }
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        EventLog.add("VISession.onShow flags=0x${Integer.toHexString(showFlags)} args=${args?.keySet()?.joinToString() ?: "null"}")
        setKeepAwake(true)
        speak("Jude session active.")
    }

    override fun onCreateContentView(): android.view.View {
        EventLog.add("VISession.onCreateContentView")
        val ctx = context
        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#F2FFFFFF"))
            setPadding(dp(24), dp(48), dp(24), dp(24))
        }

        root.addView(TextView(ctx).apply {
            text = "Jude spike session"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            gravity = Gravity.CENTER_HORIZONTAL
        })

        status = TextView(ctx).apply {
            text = "waiting for framework mic"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(0, dp(16), 0, dp(16))
        }
        root.addView(status)

        root.addView(Button(ctx).apply {
            text = "Record 5s (session mic)"
            setOnClickListener { recordFor(5000) }
        })

        root.addView(Button(ctx).apply {
            text = "Speak test"
            setOnClickListener { speak("Microphone and speech output are working.") }
        })

        root.addView(Button(ctx).apply {
            text = "Close session"
            setOnClickListener { finish() }
        })

        return root
    }

    override fun onHide() {
        EventLog.add("VISession.onHide")
        stopRecording()
        super.onHide()
    }

    override fun onDestroy() {
        EventLog.add("VISession.onDestroy")
        stopRecording()
        tts?.stop()
        tts?.shutdown()
        tts = null
        super.onDestroy()
    }

    private fun speak(text: String) {
        val engine = tts ?: return
        engine.language = Locale.US
        val result = engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "jude-spike")
        EventLog.add("TTS.speak '$text' -> $result")
    }

    private fun recordFor(durationMs: Int) {
        if (recording) return
        recording = true
        thread(name = "jude-session-mic") {
            val sampleRate = 16_000
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            EventLog.add("VISession mic minBuffer=$minBuf")
            val recorder = try {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    maxOf(minBuf, sampleRate * 2),
                )
            } catch (e: Exception) {
                EventLog.add("VISession AudioRecord ctor failed: ${e.javaClass.simpleName}: ${e.message}")
                recording = false
                return@thread
            }

            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                EventLog.add("VISession recorder NOT initialized (state=${recorder.state})")
                recorder.release()
                recording = false
                return@thread
            }

            try {
                recorder.startRecording()
                EventLog.add("VISession recording started")
                val buffer = ShortArray(sampleRate / 2)
                val end = System.currentTimeMillis() + durationMs
                var peak = 0
                var chunks = 0
                while (recording && System.currentTimeMillis() < end) {
                    val read = recorder.read(buffer, 0, buffer.size)
                    if (read > 0) {
                        chunks++
                        for (i in 0 until read) {
                            val abs = kotlin.math.abs(buffer[i].toInt())
                            if (abs > peak) peak = abs
                        }
                    } else if (read < 0) {
                        EventLog.add("VISession read error=$read")
                        break
                    }
                }
                EventLog.add("VISession recording done chunks=$chunks peak=$peak")
                status?.post { status?.text = "chunks=$chunks peak=$peak (${if (peak > 500) "signal" else "silence"})" }
            } catch (e: SecurityException) {
                EventLog.add("VISession mic SecurityException: ${e.message}")
            } finally {
                runCatching { recorder.stop() }
                recorder.release()
                recording = false
            }
        }
    }

    private fun stopRecording() {
        recording = false
    }

    private fun dp(value: Int): Int =
        (value * context.resources.displayMetrics.density).toInt()
}
