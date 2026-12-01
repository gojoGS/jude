package dev.jude.assistant.voice

import dev.jude.assistant.diagnostics.EventLog
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString.Companion.toByteString
import org.json.JSONArray
import org.json.JSONObject

/**
 * Soniox real-time STT over WebSocket.
 *
 * Audio: 16 kHz mono PCM16 frames pushed in by [VoiceCapture] through [sendAudio]. This class never
 * touches AudioRecord; capture starts on the orb tap and the pre-roll is flushed on [onOpen].
 * Config: semantic endpoint detection, language hints en+hu, context terms for the assistant domain.
 * Output: partial text for UI, final segment text when we manually finalize on push-to-talk
 * release, or on Soniox's `<end>` token when the opt-in auto-send setting is on.
 */
class SonioxSttEngine(
    private val listener: Listener,
    /** Opens the socket. Tests pass a fake so a close can be simulated without a network. */
    private val socketFactory: ((Request, WebSocketListener) -> WebSocket)? = null,
) {

    interface Listener {
        /** Best-effort live text: finalized tokens plus the current non-final tail. */
        fun onPartial(text: String)

        /** The socket is open and configured; the activity attaches its capture here. */
        fun onOpen() {}

        /** A stable utterance segment, ready to send to the agent. [language] is from Soniox LID. */
        fun onSegment(text: String, language: String)

        fun onClosed()

        fun onError(message: String)
    }

    private val client = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private val finals = StringBuilder()
    private val languageCounts = mutableMapOf<String, Int>()

    /**
     * Guards [socket] and the open flags against the capture thread: [sendAudio] and [close] both
     * take it, so a frame is queued before the close frame or refused as closed, never sent into a
     * socket that is being torn down.
     */
    private val socketLock = Any()
    private var socket: WebSocket? = null
    private var timeoutThread: Thread? = null

    @Volatile
    private var running = false

    /** True between the WebSocket handshake and close; audio can be flushed only then. */
    @Volatile
    private var socketOpen = false

    @Volatile
    private var finishing = false

    @Volatile
    private var segmentDelivered = false

    @Volatile
    private var autoEndpointEnabled = false

    /** Bumped per session so a stale finalize timeout can never touch a newer recording. */
    private var session = 0

    fun start(apiKey: String, autoEndpoint: Boolean = false) {
        if (running) {
            EventLog.add("SonioxStt already running, ignoring start")
            return
        }
        if (apiKey.isBlank()) {
            listener.onError("No Soniox API key in this build")
            return
        }
        session++
        synchronized(socketLock) {
            socket = null
            socketOpen = false
        }
        running = true
        // Both flags are per-session: leaving `finishing` set made the next recording think it
        // was already finalizing and cut itself off as soon as Soniox finalized a token.
        finishing = false
        segmentDelivered = false
        autoEndpointEnabled = autoEndpoint
        finals.setLength(0)
        languageCounts.clear()

        val request = Request.Builder()
            .url(STT_URL)
            .header("Authorization", "Bearer $apiKey")
            .build()

        EventLog.add("SonioxStt connecting")
        val socketListener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                EventLog.add("SonioxStt open code=${response.code}")
                webSocket.send(config().toString())
                // Set the field here too: a fast handshake must not leave capture with no socket.
                synchronized(socketLock) {
                    socket = webSocket
                    socketOpen = true
                }
                listener.onOpen()
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                handleMessage(text)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                EventLog.add("SonioxStt failure: ${t.javaClass.simpleName}: ${t.message}")
                if (running) listener.onError(t.message ?: t.javaClass.simpleName)
                shutdownLocal()
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                EventLog.add("SonioxStt closed code=$code reason=$reason")
                shutdownLocal()
                listener.onClosed()
            }
        }
        val created = socketFactory?.invoke(request, socketListener)
            ?: client.newWebSocket(request, socketListener)
        synchronized(socketLock) { socket = created }
    }

    /** Push-to-talk release: finalize pending tokens, then deliver the best available segment. */
    fun finishInput() {
        if (!running) return
        if (finishing) return
        finishing = true
        EventLog.add("SonioxStt finalize")
        openSocket()?.send("""{"type":"finalize"}""")

        val finalizeSession = session
        timeoutThread = thread(name = "soniox-stt-finalize") {
            try {
                Thread.sleep(1500)
            } catch (_: InterruptedException) {
                return@thread
            }
            // A new recording may have started while this timeout was sleeping, or the user may
            // have cancelled the turn: in both cases there is nothing to deliver.
            if (finalizeSession != session) return@thread
            if (!running) return@thread
            if (segmentDelivered) return@thread
            val text = finals.toString().trim()
            segmentDelivered = true
            if (text.isNotEmpty()) listener.onSegment(text, detectedLanguage()) else listener.onClosed()
            close()
        }
    }

    fun cancel() {
        if (!running) return
        EventLog.add("SonioxStt cancel")
        close()
    }

    /**
     * Pushes one PCM16 frame. [SendResult.Closed] means the stream ended first, which is the normal
     * outcome of an auto endpoint or a finalize racing the capture thread; the frame is dropped
     * without an error. [SendResult.Failed] means the stream still called itself open but refused
     * the frame, so the turn lost audio and the capture reports it.
     */
    fun sendAudio(frame: ByteArray): SendResult = synchronized(socketLock) {
        val open = socket
        when {
            !running || !socketOpen || open == null -> SendResult.Closed
            open.send(frame.toByteString()) -> SendResult.Sent
            else -> SendResult.Failed
        }
    }

    fun isRunning(): Boolean = running

    /** Audio can only be attached once the socket handshake completed. */
    fun isOpen(): Boolean = socketOpen

    /** The socket only while the stream is open; returns null once [close] has run. */
    private fun openSocket(): WebSocket? = synchronized(socketLock) {
        if (running && socketOpen) socket else null
    }

    private fun close() {
        // Null the socket under the lock before the close frame goes out: a capture thread that
        // sends afterwards gets Closed instead of a frame rejected by a dying socket.
        val s = synchronized(socketLock) {
            running = false
            socketOpen = false
            socket.also { socket = null }
        }
        val t = timeoutThread
        timeoutThread = null
        if (t != null && t != Thread.currentThread()) t.interrupt()
        if (s != null) {
            // Empty text frame ends the stream gracefully.
            s.send("")
            s.close(1000, "done")
        }
        shutdownLocal()
    }

    private fun shutdownLocal() {
        synchronized(socketLock) {
            running = false
            socketOpen = false
        }
    }

    private fun config(): JSONObject = JSONObject().apply {
        put("model", "stt-rt-v6")
        put("audio_format", "pcm_s16le")
        put("sample_rate", 16000)
        put("num_channels", 1)
        put("language_hints", JSONArray().put("en").put("hu"))
        put("enable_language_identification", true)
        put("enable_endpoint_detection", true)
        put("endpoint_latency_adjustment_level", 2)
        put("endpoint_sensitivity", 0.3)
        put("max_endpoint_delay_ms", 1500)
        put("context", JSONObject().apply {
            put("general", JSONArray().apply {
                put(JSONObject().put("key", "assistant").put("value", "Jude personal voice assistant"))
                put(
                    JSONObject()
                        .put("key", "domain")
                        .put(
                            "value",
                            "Android phone control, Spotify playback, Google Calendar, Gmail, " +
                                "contacts, drive",
                        ),
                )
            })
            put("terms", JSONArray().apply {
                put("Jude")
                put("OpenCode")
                put("Spotify")
                put("Google Calendar")
                put("Gmail")
                put("Tailscale")
            })
        })
    }

    private fun handleMessage(text: String) {
        // Messages can still arrive after cancel()/close(): never turn a discarded recording into a
        // delivered segment or an agent turn.
        if (!running) return
        val json = runCatching { JSONObject(text) }.getOrNull() ?: return
        if (json.has("error_code")) {
            fail(json)
            return
        }

        val tokens = json.optJSONArray("tokens") ?: JSONArray()
        val nonFinal = StringBuilder()
        val endpoint = applyTokens(tokens, nonFinal)

        val partial = (finals.toString() + nonFinal).trim()
        if (partial.isNotEmpty()) {
            listener.onPartial(partial)
        }

        val finished = json.optBoolean("finished", false)
        val paused = autoEndpointEnabled && endpoint && finals.isNotBlank()
        val flushed = finishing && nonFinal.isEmpty() && finals.isNotEmpty()
        if (finished || paused || flushed) {
            // Opt-in auto-send and the finalize path end the turn the same way; a pause before any
            // final text falls through and keeps the mic open.
            deliverSegment()
            close()
            listener.onClosed()
        }
    }

    private fun fail(json: JSONObject) {
        val msg = json.optString("error_message", "Soniox error ${json.optInt("error_code")}")
        EventLog.add("SonioxStt error $msg")
        listener.onError(msg)
        close()
    }

    /** Applies one token batch; true when Soniox reported an endpoint. */
    private fun applyTokens(tokens: JSONArray, nonFinal: StringBuilder): Boolean {
        var endpoint = false
        for (i in 0 until tokens.length()) {
            val token = tokens.optJSONObject(i)
            val word = token?.optString("text").orEmpty()
            if (word.startsWith("<") && word.endsWith(">")) {
                // Soniox control tokens. <end> is endpoint detection: ignored by default so
                // push-to-talk owns the turn, and opt-in auto-send ends it below. <fin> is our finalize.
                if (word == "<fin>") deliverSegment()
                if (word == "<end>") endpoint = true
            } else if (token != null) {
                if (token.optBoolean("is_final", false)) {
                    val language = token.optString("language")
                    if (language.isNotEmpty() && language != "unknown") {
                        languageCounts[language] = (languageCounts[language] ?: 0) + 1
                    }
                    finals.append(word)
                } else {
                    nonFinal.append(word)
                }
            }
        }
        return endpoint
    }

    private fun deliverSegment() {
        if (!running) return
        if (segmentDelivered) return
        val text = finals.toString().trim()
        if (text.isBlank()) return
        segmentDelivered = true
        finals.setLength(0)
        val language = detectedLanguage()
        languageCounts.clear()
        // The transcript is user content; keep it out of the persisted Diagnostics ring.
        EventLog.addPrivate("SonioxStt segment lang=$language: $text")
        listener.onSegment(text, language)
    }

    private fun detectedLanguage(): String =
        languageCounts.maxByOrNull { it.value }?.key ?: FALLBACK_LANGUAGE

    companion object {
        private const val STT_URL = "wss://stt-rt.soniox.com/transcribe-websocket"
        private const val FALLBACK_LANGUAGE = "en"
    }
}
