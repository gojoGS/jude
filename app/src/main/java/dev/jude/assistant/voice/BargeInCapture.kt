package dev.jude.assistant.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.os.Process
import android.os.SystemClock
import com.konovalov.vad.silero.VadSilero
import com.konovalov.vad.silero.config.FrameSize
import com.konovalov.vad.silero.config.Mode
import com.konovalov.vad.silero.config.SampleRate
import dev.jude.assistant.diagnostics.EventLog

/**
 * Listens for the user while the assistant is speaking, so speech over the reply can interrupt it.
 *
 * This capture is local only: it never contacts Soniox, fetches no key, and opens no socket. It
 * buffers 16 kHz PCM16 frames in a short ring and, when [BargeInGate] confirms speech, stops the
 * recorder, releases the microphone, and hands the buffered audio to the listener as the pre-roll
 * of a normal voice turn.
 *
 * The system echo canceller is attached with [AcousticEchoCanceler] on a
 * [MediaRecorder.AudioSource.VOICE_COMMUNICATION] capture. When either is unavailable the capture
 * still runs; the gate just needs a longer, more aggressive speech streak, and the log says so.
 */
class BargeInCapture(
    private val context: Context,
    private val listener: Listener,
) {

    interface Listener {
        /** Speech over playback was confirmed; [preRoll] is oldest-first PCM16. */
        fun onBargeIn(preRoll: List<ByteArray>)
    }

    /** Guards the ring only. Never held during VAD inference. */
    private val lock = Any()
    private val ring = ArrayDeque<ByteArray>()

    @Volatile
    private var running = false

    /** Bumped per start/stop so a stale audio thread cannot revive a stopped capture. */
    @Volatile
    private var session = 0

    @Volatile
    private var recorder: AudioRecord? = null
    private var thread: Thread? = null
    private var canceller: AcousticEchoCanceler? = null

    /** Starts the monitor, replacing any previous one. False when the microphone cannot be used. */
    fun start(): Boolean {
        if (running) return true
        val record = openRecord() ?: return false
        val aecOn = attachEchoCanceller(record)
        val mySession = ++session
        synchronized(lock) { ring.clear() }

        val started = runCatching { record.startRecording() }.isSuccess
        if (!started) {
            runCatching { record.release() }
            releaseCanceller()
            EventLog.add("BargeIn startRecording failed")
            return false
        }

        recorder = record
        running = true
        thread = Thread({ audioLoop(record, mySession, BargeInGate(aecOn)) }, "jude-barge-in").apply {
            start()
        }
        EventLog.add("BargeIn listening over playback aec=$aecOn")
        return true
    }

    /** Stops the monitor and releases the microphone. Idempotent. */
    fun stop() {
        running = false
        session++
        val record = recorder
        recorder = null
        runCatching { record?.stop() }
        val audioThread = thread
        thread = null
        if (audioThread != null && audioThread != Thread.currentThread()) {
            audioThread.interrupt()
            runCatching { audioThread.join(600) }
        }
        runCatching { record?.release() }
        releaseCanceller()
        synchronized(lock) { ring.clear() }
    }

    private fun openRecord(): AudioRecord? {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            EventLog.add("BargeIn skipped: no microphone permission")
            return null
        }
        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        val bufferBytes = maxOf(if (minBuffer > 0) minBuffer * 2 else 0, 64000)
        // Voice communication is the routing the platform echo-cancels; voice recognition is the
        // fallback when the device refuses that source.
        val sources = intArrayOf(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
        )
        for (source in sources) {
            val record = runCatching {
                AudioRecord(
                    source,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferBytes,
                )
            }.getOrNull() ?: continue
            if (record.state == AudioRecord.STATE_INITIALIZED) return record
            runCatching { record.release() }
        }
        EventLog.add("BargeIn AudioRecord unavailable")
        return null
    }

    /** Returns whether the canceller was created, enabled, and confirmed enabled. */
    private fun attachEchoCanceller(record: AudioRecord): Boolean {
        val effect = runCatching { AcousticEchoCanceler.create(record.audioSessionId) }.getOrNull()
        val enabled = effect != null &&
            runCatching {
                effect.enabled = true
                effect.enabled
            }.getOrDefault(false)
        if (!enabled) {
            runCatching { effect?.release() }
            EventLog.add("BargeIn echo canceller unavailable; stricter speech gate")
            return false
        }
        canceller = effect
        return true
    }

    private fun releaseCanceller() {
        val effect = canceller
        canceller = null
        runCatching { effect?.release() }
    }

    private fun audioLoop(record: AudioRecord, mySession: Int, gate: BargeInGate) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        val vad = openVad(gate)
        val samples = ShortArray(FRAME_SAMPLES)
        val scratch = ByteArray(FRAME_SAMPLES * 2)
        val startedAt = SystemClock.elapsedRealtime()
        var captured: List<ByteArray> = emptyList()
        var confirmed = false
        runCatching {
            while (!confirmed && running && mySession == session) {
                val read = record.read(samples, 0, samples.size)
                if (read < 0) {
                    EventLog.add("BargeIn read error=$read")
                    break
                }
                if (read > 0) {
                    val chunk = encode(samples, read, scratch)
                    synchronized(lock) {
                        ring.addLast(chunk)
                        while (ring.size > RING_FRAMES) ring.removeFirst()
                    }
                    if (vad != null && read == FRAME_SAMPLES) {
                        val speech = runCatching { vad.isSpeech(samples) }.getOrDefault(false)
                        confirmed = gate.onFrame(speech, SystemClock.elapsedRealtime() - startedAt)
                        if (confirmed) {
                            // Keep only the utterance: the confirmed streak and its onset, not
                            // the echo that preceded it while the assistant was still talking.
                            synchronized(lock) { captured = ring.toList().takeLast(gate.keepFrames) }
                        }
                    }
                }
            }
        }.onFailure {
            EventLog.add("BargeIn audio error: ${it.javaClass.simpleName}: ${it.message}")
        }
        // Release the microphone before reporting, so the turn's own capture can open it next.
        running = false
        runCatching { vad?.close() }
        runCatching { record.stop() }
        runCatching { record.release() }
        if (recorder === record) recorder = null
        if (captured.isNotEmpty()) {
            EventLog.add("BargeIn speech over playback, ${captured.size} pre-roll frames")
            listener.onBargeIn(captured)
        }
    }

    private fun openVad(gate: BargeInGate): VadSilero? = runCatching {
        VadSilero(
            context.applicationContext,
            SampleRate.SAMPLE_RATE_16K,
            FrameSize.FRAME_SIZE_512,
            // Without echo cancellation Silero must be more suspicious of anything it hears.
            if (gate.hasEchoCanceller) Mode.NORMAL else Mode.AGGRESSIVE,
            speechDurationMs = 300,
            silenceDurationMs = 300,
        )
    }.onFailure {
        EventLog.add("BargeIn VAD unavailable: ${it.javaClass.simpleName}: ${it.message}")
    }.getOrNull()

    /** Little-endian PCM16, matching the Soniox `pcm_s16le` config. */
    private fun encode(samples: ShortArray, count: Int, scratch: ByteArray): ByteArray {
        for (i in 0 until count) {
            val value = samples[i].toInt()
            scratch[i * 2] = (value and 0xFF).toByte()
            scratch[i * 2 + 1] = ((value shr 8) and 0xFF).toByte()
        }
        return scratch.copyOf(count * 2)
    }

    companion object {
        private const val SAMPLE_RATE = 16000
        private const val FRAME_SAMPLES = 512

        /** 160 frames is 5.1 s, the same window [VoiceCapture] keeps as its pre-roll. */
        private const val RING_FRAMES = 160
    }
}
