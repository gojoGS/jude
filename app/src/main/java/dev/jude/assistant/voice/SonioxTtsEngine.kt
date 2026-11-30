package dev.jude.assistant.voice

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Base64
import dev.jude.assistant.diagnostics.EventLog
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject

/**
 * Soniox real-time TTS over WebSocket, played through a streaming AudioTrack.
 *
 * One utterance owns one WebSocket, one queue and one stream_id. Socket callbacks only ever touch
 * their own utterance's queue, so a late close from a previous stream can never end the current
 * playback. Playback waits for the AudioTrack to actually reach the last written frame before the
 * track is released, instead of discarding buffered audio when the last network chunk arrives.
 */
class SonioxTtsEngine {

    interface Listener {
        fun onSpeakingStarted()

        fun onFinished()

        fun onError(message: String)
    }

    private val client = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private var track: AudioTrack? = null
    private var writer: Thread? = null
    private var listener: Listener? = null

    @Volatile
    private var current: Utterance? = null

    private class Utterance(val streamId: String) {
        val queue = LinkedBlockingQueue<ByteArray>()

        @Volatile
        var socket: WebSocket? = null

        @Volatile
        var cancelled = false

        @Volatile
        var chunksReceived = 0

        @Volatile
        var totalAudioBytes = 0
    }

    fun speak(
        text: String,
        language: String,
        voice: String,
        speed: Float,
        apiKey: String,
        listener: Listener,
    ) {
        if (apiKey.isBlank()) {
            listener.onError("No Soniox API key in this build")
            return
        }
        val sanitized = text.trim()
        if (sanitized.isEmpty()) return
        val safeVoice = voice.trim().ifEmpty { VoiceProfile.DEFAULT_VOICE }
        val safeSpeed = VoiceProfile.clampSpeed(speed)

        stop()
        this.listener = listener
        val utterance = Utterance("jude-${UUID.randomUUID()}")
        current = utterance
        startWriter(utterance)

        val request = Request.Builder()
            .url(TTS_URL)
            .header("Authorization", "Bearer $apiKey")
            .build()

        EventLog.add(
            "SonioxTts speak chars=${sanitized.length} lang=$language voice=$safeVoice " +
                "speed=$safeSpeed id=${utterance.streamId.takeLast(8)}",
        )
        val socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (utterance.cancelled) {
                    runCatching { webSocket.close(1000, "cancelled") }
                    return
                }
                utterance.socket = webSocket
                EventLog.add("SonioxTts open code=${response.code}")
                webSocket.send(config(utterance.streamId, language, safeVoice, safeSpeed).toString())
                webSocket.send(
                    JSONObject().apply {
                        put("text", sanitized)
                        put("text_end", true)
                        put("stream_id", utterance.streamId)
                    }.toString(),
                )
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                handleMessage(text, utterance)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (utterance.cancelled) {
                    utterance.queue.offer(END_OF_AUDIO)
                    return
                }
                EventLog.add("SonioxTts failure: ${t.javaClass.simpleName}: ${t.message}")
                failUtterance(utterance, t.message ?: t.javaClass.simpleName)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                EventLog.add("SonioxTts closed code=$code reason=$reason")
                utterance.queue.offer(END_OF_AUDIO)
            }
        })
        utterance.socket = socket
    }

    /** Cancels the current utterance immediately: no drain, no completion callback. */
    fun stop() {
        val utterance = current ?: run {
            listener = null
            return
        }
        current = null
        utterance.cancelled = true
        utterance.queue.clear()
        utterance.queue.offer(END_OF_AUDIO)
        utterance.socket?.let { ws ->
            runCatching {
                ws.send(JSONObject().apply {
                    put("stream_id", utterance.streamId)
                    put("cancel", true)
                }.toString())
            }
            runCatching { ws.close(1000, "cancelled") }
        }
        utterance.socket = null
        track?.let { t ->
            runCatching { t.pause() }
            runCatching { t.flush() }
        }
        listener = null
        EventLog.add("SonioxTts stop id=${utterance.streamId.takeLast(8)}")
    }

    private fun failUtterance(utterance: Utterance, message: String) {
        utterance.queue.offer(END_OF_AUDIO)
        runCatching { utterance.socket?.close(1000, "error") }
        utterance.socket = null
        if (current === utterance) {
            current = null
            val l = listener
            listener = null
            l?.onError(message)
        }
    }

    private fun config(
        streamId: String,
        language: String,
        voice: String,
        speed: Float,
    ): JSONObject = JSONObject().apply {
        put("model", "tts-rt-v2")
        put("language", language)
        put("voice", voice)
        put("speed", speed.toDouble())
        put("audio_format", "pcm_s16le")
        put("sample_rate", SAMPLE_RATE)
        put("stream_id", streamId)
    }

    private fun handleMessage(text: String, utterance: Utterance) {
        val json = runCatching { JSONObject(text) }.getOrNull() ?: return
        if (json.optString("stream_id") != utterance.streamId) return
        if (utterance.cancelled) return

        if (json.has("error_code")) {
            val msg = json.optString("error_message", "Soniox TTS error ${json.optInt("error_code")}")
            EventLog.add("SonioxTts error $msg")
            failUtterance(utterance, msg)
            return
        }

        json.optString("audio").takeIf { it.isNotEmpty() }?.let { b64 ->
            val bytes = runCatching { Base64.decode(b64, Base64.DEFAULT) }.getOrNull()
            if (bytes != null && bytes.isNotEmpty()) {
                utterance.totalAudioBytes += bytes.size
                utterance.chunksReceived++
                utterance.queue.offer(bytes)
            }
        }

        if (json.optBoolean("audio_end", false)) {
            EventLog.add("SonioxTts audio_end chunks=${utterance.chunksReceived} bytes=${utterance.totalAudioBytes}")
            utterance.queue.offer(END_OF_AUDIO)
        }

        if (json.optBoolean("terminated", false)) {
            EventLog.add("SonioxTts terminated")
            runCatching { utterance.socket?.close(1000, "done") }
            utterance.socket = null
        }
    }

    private fun startWriter(utterance: Utterance) {
        writer = thread(name = "soniox-tts-writer") {
            var started = false
            var framesWritten = 0L
            EventLog.add("SonioxTts writer start")
            try {
                while (true) {
                    val chunk = utterance.queue.take()
                    val stale = chunk === END_OF_AUDIO || current !== utterance
                    val t = if (stale) null else ensureTrack()
                    if (t == null) break
                    if (!started) {
                        started = true
                        t.play()
                        listener?.onSpeakingStarted()
                    }
                    var offset = 0
                    while (offset < chunk.size) {
                        if (current !== utterance) return@thread
                        val written = t.write(chunk, offset, chunk.size - offset)
                        if (written <= 0) {
                            EventLog.add("SonioxTts write failed=$written")
                            break
                        }
                        offset += written
                    }
                    framesWritten += (offset / 2).toLong()
                }
            } catch (e: InterruptedException) {
                EventLog.add("SonioxTts writer interrupted")
            } catch (
                // AudioTrack fails through vendor runtime exceptions while streaming.
                @Suppress("TooGenericExceptionCaught") expected: Exception,
            ) {
                EventLog.add("SonioxTts writer error: ${expected.javaClass.simpleName}: ${expected.message}")
            } finally {
                if (current === utterance) {
                    drainAndRelease(framesWritten)
                    current = null
                    val l = listener
                    listener = null
                    l?.onFinished()
                }
            }
        }
    }

    /**
     * Waits until the AudioTrack has played everything written for this utterance.
     * Without this, releasing the track at `audio_end` truncates the tail of the sentence.
     */
    private fun drainAndRelease(framesWritten: Long) {
        val t = track
        if (t != null && framesWritten > 0) {
            val timeoutMs = 2000L + framesWritten * 1000L / SAMPLE_RATE
            val deadline = System.currentTimeMillis() + timeoutMs
            var drained = false
            while (!drained && System.currentTimeMillis() < deadline) {
                val head = t.playbackHeadPosition.toLong() and 0xFFFFFFFFL
                drained = head >= framesWritten
                if (!drained) {
                    try {
                        Thread.sleep(20)
                    } catch (_: InterruptedException) {
                        drained = true
                    }
                }
            }
            val head = t.playbackHeadPosition.toLong() and 0xFFFFFFFFL
            EventLog.add("SonioxTts played head=$head frames=$framesWritten")
        }
        releaseTrack()
    }

    private fun ensureTrack(): AudioTrack? {
        track?.let { return it }
        val minBuf = AudioTrack.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        val t = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(maxOf(minBuf * 2, SAMPLE_RATE / 2))
                .build()
        }.onFailure {
            EventLog.add("SonioxTts AudioTrack failed: ${it.message}")
            return null
        }.getOrNull() ?: return null
        if (t.state != AudioTrack.STATE_INITIALIZED) {
            EventLog.add("SonioxTts AudioTrack state=${t.state}")
            t.release()
            return null
        }
        t.setVolume(1f)
        EventLog.add("SonioxTts AudioTrack ready rate=$SAMPLE_RATE buf=${t.bufferSizeInFrames}")
        track = t
        return t
    }

    private fun releaseTrack() {
        track?.let {
            runCatching { it.stop() }
            it.release()
        }
        track = null
    }

    companion object {
        private const val TTS_URL = "wss://tts-rt.soniox.com/tts-websocket"
        private const val SAMPLE_RATE = 24000
        private val END_OF_AUDIO = ByteArray(0)
    }
}
