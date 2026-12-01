package dev.jude.assistant.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Process
import com.konovalov.vad.silero.VadSilero
import com.konovalov.vad.silero.config.FrameSize
import com.konovalov.vad.silero.config.Mode
import com.konovalov.vad.silero.config.SampleRate
import dev.jude.assistant.diagnostics.EventLog
import kotlin.math.sqrt

/**
 * Client-side microphone capture with a pre-roll ring buffer and an optional Silero VAD gate.
 *
 * Capture starts on the orb tap, long before the Soniox key fetch and WebSocket handshake finish.
 * Frames are kept in a ~5 s ring; [attach] flushes that ring oldest-first once the socket opens,
 * so the words spoken during connect (including a key-fetch retry) are not lost. When the gate is
 * on, nothing is attached (and Soniox is never contacted) until Silero confirms speech.
 *
 * The audio thread owns AudioRecord. VAD inference happens there too, never on the main thread.
 */
class VoiceCapture(
    private val context: Context,
    private val listener: Listener,
) {

    interface Listener {
        /** Rough 0..1 loudness of the current audio frame, for the orb animation. */
        fun onLevel(level: Float)

        /** First speech frame of this session, per the VAD gate. Called at most once. */
        fun onSpeechStart()

        fun onError(message: String)
    }

    /** Guards the sender and the pre-roll ring. Never held during VAD inference. */
    private val lock = Any()
    private val preRoll = ArrayDeque<ByteArray>()
    private var sender: ((ByteArray) -> SendResult)? = null

    @Volatile
    private var running = false

    @Volatile
    private var gateOnSpeech = false

    /** True once speech is confirmed, or immediately when the gate is off. */
    @Volatile
    private var gateOpen = true

    /** Bumped per start/stop so a stale audio thread cannot keep delivering frames. */
    @Volatile
    private var session = 0

    private var recorder: AudioRecord? = null
    private var thread: Thread? = null

    /** The VAD instance for the current session, created and closed by the audio thread. */
    private var vad: VadSilero? = null

    /**
     * Starts a capture session, replacing any previous one. Returns false when the microphone
     * cannot be opened, in which case the listener already received the error.
     *
     * [gateOnSpeech] keeps the stream local (and buffers the pre-roll) until Silero reports speech.
     * With it off, the gate is open from the first frame and the caller may connect immediately.
     *
     * [seed] seeds the pre-roll with audio captured elsewhere, so a barge-in keeps the words it
     * already heard before the spoken reply was cancelled. Oldest frame first.
     */
    @SuppressLint("MissingPermission")
    fun start(gateOnSpeech: Boolean, seed: List<ByteArray> = emptyList()): Boolean {
        stop()

        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        // 64 kB holds 2 s of 16 kHz mono PCM16, enough for the VAD's ~100 ms model init.
        val bufferBytes = maxOf(if (minBuf > 0) minBuf * 2 else 0, 64000)
        val record = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferBytes,
            )
        } catch (
            // AudioRecord construction fails with vendor-specific runtime exceptions.
            @Suppress("TooGenericExceptionCaught") expected: Exception,
        ) {
            EventLog.add("VoiceCapture AudioRecord failed: ${expected.message}")
            listener.onError("Microphone unavailable")
            return false
        }

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            EventLog.add("VoiceCapture AudioRecord not initialized")
            listener.onError("Microphone unavailable")
            return false
        }

        synchronized(lock) {
            sender = null
            preRoll.clear()
            seed.takeLast(PRE_ROLL_FRAMES).forEach { preRoll.addLast(it) }
        }
        this.gateOnSpeech = gateOnSpeech
        gateOpen = !gateOnSpeech
        val mySession = ++session

        val started = runCatching { record.startRecording() }.isSuccess
        if (!started) {
            record.release()
            EventLog.add("VoiceCapture startRecording failed")
            listener.onError("Microphone unavailable")
            return false
        }

        recorder = record
        running = true
        thread = Thread({ audioLoop(record, mySession) }, "jude-voice-capture").apply {
            start()
        }
        EventLog.add("VoiceCapture start gate=$gateOnSpeech")
        return true
    }

    /**
     * Attaches the socket sender and flushes every buffered frame in order. Called from the UI
     * thread when Soniox opens; after this, frames go straight to [send].
     *
     * A [SendResult.Failed] send stops capture and reports an error instead of silently dropping
     * the turn. [SendResult.Closed] is not a failure: the stream ended while its last buffered
     * frames were still in flight, so capture stops quietly and the socket teardown reports the end.
     */
    fun attach(send: (ByteArray) -> SendResult) {
        val outcome = synchronized(lock) {
            sender = send
            drainPreRoll(preRoll, send)
        }
        when (outcome) {
            SendResult.Sent -> Unit
            SendResult.Failed -> {
                EventLog.add("VoiceCapture send failed during flush")
                stop()
                listener.onError("Sending audio failed")
            }
            SendResult.Closed -> {
                // The stream ended under the flush; release the microphone without an error.
                stop()
            }
        }
    }

    /** Stops capture, closes the VAD, and clears the sender and pre-roll. Idempotent. */
    fun stop() {
        running = false
        session++
        val record = recorder
        runCatching { record?.stop() }

        val audioThread = thread
        thread = null
        if (audioThread != null && audioThread != Thread.currentThread()) {
            audioThread.interrupt()
            runCatching { audioThread.join(800) }
        }

        recorder = null
        runCatching { record?.release() }

        // Normal exits close the VAD in the audio thread's finally block. Only close here if that
        // thread is gone; closing while inference is running would free the model under it.
        val activeVad = vad
        if (audioThread == null || !audioThread.isAlive) {
            vad = null
            runCatching { activeVad?.close() }
        }

        synchronized(lock) {
            sender = null
            preRoll.clear()
        }
        gateOpen = true
    }

    private fun audioLoop(record: AudioRecord, mySession: Int) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        val samples = ShortArray(FRAME_SAMPLES)
        val scratch = ByteArray(FRAME_SAMPLES * 2)
        var localVad: VadSilero? = null

        if (gateOnSpeech) {
            localVad = try {
                VadSilero(
                    context.applicationContext,
                    SampleRate.SAMPLE_RATE_16K,
                    FrameSize.FRAME_SIZE_512,
                    Mode.NORMAL,
                    speechDurationMs = 100,
                    silenceDurationMs = 600,
                ).also { vad = it }
            } catch (
                // The native VAD reports failures through Throwable, including linker errors.
                @Suppress("TooGenericExceptionCaught") expected: Throwable,
            ) {
                EventLog.add("VoiceCapture VAD init failed: ${expected.javaClass.simpleName}: ${expected.message}")
                null
            }
            // A broken model must not swallow the turn: stream on, just without the gate.
            if (localVad == null) openGate("VAD unavailable")
        }

        try {
            var levelTick = 0
            while (running && mySession == session) {
                val read = record.read(samples, 0, samples.size)
                if (read < 0) {
                    EventLog.add("VoiceCapture read error=$read")
                    notifyError("Microphone read failed")
                    break
                }
                if (read > 0) {
                    // ~10 UI updates per second is enough for the orb; 31 would just add main-thread churn.
                    if (levelTick++ % 3 == 0) reportLevel(samples, read)
                    val chunk = encode(samples, read, scratch)
                    deliver(chunk, samples, read, localVad)
                }
            }
        } catch (
            // The capture loop must report and stop, whatever the audio stack throws.
            @Suppress("TooGenericExceptionCaught") expected: Exception,
        ) {
            EventLog.add("VoiceCapture audio error: ${expected.javaClass.simpleName}: ${expected.message}")
            notifyError("Microphone error")
        } finally {
            running = false
            if (vad === localVad) vad = null
            runCatching { localVad?.close() }
            runCatching { record.stop() }
        }
    }

    private fun deliver(
        chunk: ByteArray,
        samples: ShortArray,
        count: Int,
        localVad: VadSilero?,
    ) {
        val send: ((ByteArray) -> SendResult)?
        synchronized(lock) {
            send = sender
            if (send == null) {
                preRoll.addLast(chunk)
                while (preRoll.size > PRE_ROLL_FRAMES) preRoll.removeFirst()
            }
        }

        if (send != null) {
            when (send(chunk)) {
                SendResult.Sent -> Unit
                SendResult.Closed -> {
                    // The socket closed (endpoint, finalize, or cancel) while this frame was in
                    // flight. The turn already has its segment, so this is a normal end, not an
                    // error: stop reading and let stop() release the microphone.
                    running = false
                }
                SendResult.Failed -> {
                    EventLog.add("VoiceCapture send failed")
                    running = false
                    notifyError("Sending audio failed")
                }
            }
            return
        }

        // Keep buffering silence and early speech until attach() so the handshake is covered.
        if (!gateOnSpeech || gateOpen || count != FRAME_SAMPLES) return

        val speech = try {
            // The library expects exactly one 512-sample frame; partial reads wait for the next.
            localVad?.isSpeech(samples) ?: false
        } catch (
            // The native VAD reports failures through Throwable, including linker errors.
            @Suppress("TooGenericExceptionCaught") expected: Throwable,
        ) {
            EventLog.add("VoiceCapture VAD failed: ${expected.javaClass.simpleName}: ${expected.message}")
            openGate("VAD inference failed")
            return
        }
        if (speech) openGate("speech detected")
    }

    /** Opens the gate once per session and tells the activity to fetch the STT key. */
    private fun openGate(reason: String) {
        if (!running || gateOpen) return
        gateOpen = true
        EventLog.add("VoiceCapture gate open: $reason")
        listener.onSpeechStart()
    }

    private fun notifyError(message: String) {
        EventLog.add("VoiceCapture error: $message")
        listener.onError(message)
    }

    private fun reportLevel(samples: ShortArray, count: Int) {
        var energy = 0.0
        for (i in 0 until count) {
            val sample = samples[i].toDouble()
            energy += sample * sample
        }
        if (count == 0) return
        val rms = sqrt(energy / count) / 32768.0
        listener.onLevel((rms * 4.0).coerceIn(0.0, 1.0).toFloat())
    }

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
        /**
         * 160 frames is 5.1 s of audio. The ring only fills while no sender is attached, so a fast
         * connect flushes just the handshake window, while a slow or retried key fetch still keeps
         * the whole utterance.
         */
        private const val PRE_ROLL_FRAMES = 160
    }
}

/**
 * Sends buffered frames oldest-first and stops at the first one the sink did not take, dropping
 * whatever is left after it.
 *
 * The first non-[SendResult.Sent] result decides the session: an auto endpoint can close the stream
 * while the pre-roll is still flushing, and the caller must stop quietly instead of reporting the
 * remaining frames as failures. Kept free of Android types so the ordering is pinned by a unit test.
 */
internal fun drainPreRoll(
    frames: ArrayDeque<ByteArray>,
    send: (ByteArray) -> SendResult,
): SendResult {
    while (frames.isNotEmpty()) {
        val result = send(frames.removeFirst())
        if (result != SendResult.Sent) {
            frames.clear()
            return result
        }
    }
    return SendResult.Sent
}
