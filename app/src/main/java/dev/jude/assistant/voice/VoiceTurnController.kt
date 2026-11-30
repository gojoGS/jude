package dev.jude.assistant.voice

import android.content.Context
import android.os.Handler
import android.os.Looper
import dev.jude.assistant.backend.TokenProvider
import dev.jude.assistant.conversation.AssistantState
import dev.jude.assistant.diagnostics.EventLog

/**
 * Owns the microphone turn: capture start/stop/pause, the Soniox STT socket lifecycle, the
 * no-speech timeout, the one-shot speech-key retry, and the separate dictation mode.
 *
 * The screen keeps the view and turn state: every decision here is reported through [Callbacks]
 * (state, partial text, final segment, errors), and the pure flags/generations live in
 * [VoiceTurnState]. Callbacks are always delivered on the main thread.
 */
internal class VoiceTurnController(
    private val context: Context,
    private val tokens: () -> TokenProvider,
    private val callbacks: Callbacks,
) {

    interface Callbacks {
        /** Requests a view state; the screen owns the actual `setState`. */
        fun onState(state: AssistantState)

        fun onLevel(level: Float)

        /** Live transcript for a voice turn. */
        fun onPartial(text: String)

        /** Live transcript for dictation; the screen merges it into the composer. */
        fun onDictationPartial(text: String)

        /** A final voice segment, ready to persist and send as a turn. */
        fun onSegment(text: String, language: String)

        /** Dictation ended; [merged] is the composer text, or null when there was no segment. */
        fun onDictationFinished(merged: String?)

        fun onDictationUi(active: Boolean)

        /** Dictation is waiting for its final segment; only the composer hint changes. */
        fun onDictationFinishingUi()

        /** The mic is stopped and Soniox is finalizing the segment. */
        fun onTranscribing()

        /** The gate opened but no speech arrived before the timeout. */
        fun onNoSpeech()

        fun onError(message: String)

        /** True while a reply or its speech is in flight, so a socket close keeps the busy state. */
        fun isReplyBusy(): Boolean
    }

    private val handler = Handler(Looper.getMainLooper())
    private var disposed = false
    private val state = VoiceTurnState()

    /** Who opened the current turn; it only changes the silent-wait timeout and its notice. */
    private var origin = VoiceTurnOrigin.TAP

    val listening: Boolean get() = state.listening
    val dictating: Boolean get() = state.dictating
    val paused: Boolean get() = state.paused

    /** True while an audio session owns the mic (a turn or dictation). */
    val active: Boolean get() = state.listening || state.dictating

    /** Set while the system microphone prompt is open, so the grant resumes the right action. */
    var wantsDictation = false

    private val voice: VoiceCapture = VoiceCapture(context, object : VoiceCapture.Listener {
        override fun onLevel(level: Float) {
            handler.post {
                if (!disposed) callbacks.onLevel(level)
            }
        }

        override fun onSpeechStart() {
            handler.post { if (!disposed) onSpeechDetected() }
        }

        override fun onError(message: String) {
            handler.post {
                if (!disposed && (state.listening || state.dictating)) callbacks.onError(message)
            }
        }
    })

    private val stt: SonioxSttEngine = SonioxSttEngine(object : SonioxSttEngine.Listener {
        override fun onPartial(text: String) {
            handler.post {
                if (disposed) return@post
                if (state.dictating) callbacks.onDictationPartial(text) else callbacks.onPartial(text)
            }
        }

        override fun onOpen() {
            handler.post {
                if (disposed) return@post
                when {
                    state.dictating -> attachVoice()
                    state.listening -> {
                        // A paused turn stays paused; resume attaches the fresh capture.
                        if (!state.paused) {
                            callbacks.onState(AssistantState.LISTENING)
                            attachVoice()
                        }
                    }
                }
            }
        }

        override fun onSegment(text: String, language: String) {
            handler.post {
                if (disposed) return@post
                if (state.dictating) {
                    // Dictation: the final transcript goes into the composer, never the agent.
                    finishDictation(text)
                    return@post
                }
                state.abandonCapture()
                handler.removeCallbacks(noSpeechTimeout)
                voice.stop()
                stt.cancel()
                callbacks.onPartial("")
                callbacks.onSegment(text, language)
            }
        }

        override fun onClosed() {
            handler.post {
                if (disposed) return@post
                handler.removeCallbacks(noSpeechTimeout)
                val wasListening = state.listening
                state.abandonCapture()
                voice.stop()
                callbacks.onLevel(0f)
                if (state.dictating) {
                    finishDictation(null)
                    return@post
                }
                if (wasListening) {
                    callbacks.onPartial("")
                    callbacks.onState(AssistantState.IDLE)
                } else if (!callbacks.isReplyBusy()) {
                    callbacks.onState(AssistantState.IDLE)
                }
            }
        }

        override fun onError(message: String) {
            handler.post {
                if (disposed) return@post
                handler.removeCallbacks(noSpeechTimeout)
                state.abandonCapture()
                voice.stop()
                if (state.dictating) {
                    finishDictation(null)
                    callbacks.onError("Speech error: $message")
                    return@post
                }
                callbacks.onPartial("")
                callbacks.onError("Speech error: $message")
            }
        }
    })

    /**
     * Gate mode only: a tap followed by silence must not hold the mic or contact Soniox forever.
     * Cancelled as soon as speech is detected or the user stops the turn.
     *
     * A hands-free or barge-in turn uses the shorter, quiet timeout: the mic reopening is already
     * an exception the user asked for, so silence closes it without a "nothing heard" notice.
     */
    private val noSpeechTimeout = Runnable {
        if (disposed || !state.listening || state.speechStarted) return@Runnable
        state.abandonCapture()
        voice.stop()
        callbacks.onLevel(0f)
        callbacks.onPartial("")
        callbacks.onState(AssistantState.IDLE)
        if (origin == VoiceTurnOrigin.TAP) {
            callbacks.onNoSpeech()
            EventLog.add("No speech detected, capture stopped")
        } else {
            EventLog.add("Hands-free: no speech within ${gateTimeoutMs(origin) / 1000}s, mic closed")
        }
    }

    /**
     * One retry of the speech-key fetch. The mic keeps buffering into the pre-roll while this is
     * pending, so a dropped backend connection of a second or two costs nothing.
     */
    private val keyRetry = Runnable {
        if (state.listening && state.speechStarted && !state.paused) {
            fetchSttKey(attempt = 1, turn = state.voiceTurn)
        }
    }

    /** Safety net when the stream never delivers a final segment after the mic is stopped. */
    private val dictationFallback = Runnable {
        if (state.dictating && state.dictationFinalizing) finishDictation(null)
    }

    /**
     * Starts a voice turn: capture is hot before any key fetch, so the pre-roll covers connect.
     *
     * [origin] selects the quiet timeout and whether the VAD gate must re-confirm speech; [preRoll]
     * carries audio captured before this call (a barge-in turn).
     */
    fun startTurn(
        origin: VoiceTurnOrigin = VoiceTurnOrigin.TAP,
        preRoll: List<ByteArray> = emptyList(),
    ) {
        callbacks.onPartial("")
        this.origin = origin
        state.beginTurn()
        handler.removeCallbacks(noSpeechTimeout)
        handler.removeCallbacks(keyRetry)
        // The mic is hot, but nothing is on the wire until the VAD opens the gate.
        callbacks.onState(AssistantState.ARMED)

        val gate = VoiceSettings.vadGate(context)
        if (!voice.start(gateOnSpeech = gate, seed = preRoll)) {
            state.failTurn()
            callbacks.onError("Microphone unavailable")
            return
        }
        if (!gate || origin == VoiceTurnOrigin.BARGE_IN) {
            // Nothing to wait for: a barge-in already confirmed speech locally, and an open gate
            // was always connected immediately. Flush the pre-roll on open.
            onSpeechDetected()
        } else {
            handler.postDelayed(noSpeechTimeout, gateTimeoutMs(origin))
        }
    }

    /** Push-to-talk release: stop the mic and finalize the socket when speech actually started. */
    fun stopListening() {
        if (!state.listening) return
        val hadSpeech = state.finishCapture()
        handler.removeCallbacks(noSpeechTimeout)
        handler.removeCallbacks(keyRetry)
        voice.stop()
        callbacks.onLevel(0f)

        // Silence, or a tap before the socket opened: there is nothing to transcribe.
        if (!hadSpeech || !stt.isRunning()) {
            stt.cancel()
            callbacks.onPartial("")
            callbacks.onState(AssistantState.IDLE)
            return
        }
        callbacks.onState(AssistantState.THINKING)
        callbacks.onTranscribing()
        stt.finishInput()
    }

    /** Cancels a turn that has not reached the socket yet, including the waiting-for-speech state. */
    fun cancelTurn() {
        state.cancelTurn()
        handler.removeCallbacks(noSpeechTimeout)
        handler.removeCallbacks(keyRetry)
        voice.stop()
        callbacks.onLevel(0f)
        stt.cancel()
        callbacks.onPartial("")
        callbacks.onState(AssistantState.IDLE)
        EventLog.add("Voice turn discarded")
    }

    /** Stops the microphone but keeps the Soniox socket and its transcript alive. */
    fun pauseListening() {
        if (!state.pause()) return
        handler.removeCallbacks(noSpeechTimeout)
        handler.removeCallbacks(keyRetry)
        voice.stop()
        callbacks.onLevel(0f)
        callbacks.onState(AssistantState.PAUSED)
        EventLog.add("Listening paused")
    }

    fun resumeListening() {
        if (!state.listening || !state.paused) return
        state.resume()
        if (state.speechStarted && stt.isRunning()) {
            // The socket exists: restart capture and keep feeding the same session.
            if (!voice.start(gateOnSpeech = false)) {
                callbacks.onError("Microphone unavailable")
                return
            }
            if (stt.isOpen()) {
                callbacks.onState(AssistantState.LISTENING)
                attachVoice()
            } else {
                callbacks.onState(AssistantState.CONNECTING)
            }
            EventLog.add("Listening resumed, session kept")
            return
        }
        // No session yet (paused during the VAD wait): start the turn over locally.
        state.resetSpeechStarted()
        val gate = VoiceSettings.vadGate(context)
        if (!voice.start(gateOnSpeech = gate)) {
            callbacks.onError("Microphone unavailable")
            return
        }
        callbacks.onState(AssistantState.ARMED)
        if (gate) {
            handler.postDelayed(noSpeechTimeout, gateTimeoutMs(origin))
        } else {
            onSpeechDetected()
        }
        EventLog.add("Listening resumed")
    }

    /**
     * The VAD gate opened (or the gate is off). Fetch the short-lived key and open Soniox, once per
     * turn. Speech already captured keeps buffering until the socket is ready.
     */
    private fun onSpeechDetected() {
        if (!state.markSpeechDetected()) return
        handler.removeCallbacks(noSpeechTimeout)
        EventLog.add("Speech detected, connecting Soniox")
        fetchSttKey(attempt = 0, turn = state.voiceTurn)
    }

    /**
     * Fetches the short-lived key and opens Soniox, once per turn. Speech already captured keeps
     * buffering in the pre-roll. A transport failure gets one quick retry before the turn is lost.
     */
    private fun fetchSttKey(attempt: Int, turn: Int) {
        // A paused turn must not be dragged back to Connecting by a late key fetch.
        if (!state.paused) callbacks.onState(AssistantState.CONNECTING)

        tokens().fetch("stt") { result ->
            handler.post {
                if (disposed || !state.isTurnCurrent(turn)) return@post
                result.onSuccess { key ->
                    if (!state.paused) callbacks.onState(AssistantState.CONNECTING)
                    stt.start(key, VoiceSettings.autoSend(context))
                }.onFailure { e ->
                    if (attempt == 0) {
                        EventLog.add("Speech key fetch failed, retrying once: ${e.message}")
                        handler.postDelayed(keyRetry, KEY_RETRY_DELAY_MS)
                        return@post
                    }
                    state.failTurn()
                    handler.removeCallbacks(keyRetry)
                    voice.stop()
                    callbacks.onLevel(0f)
                    callbacks.onError(voiceKeyError(e))
                }
            }
        }
    }

    private fun attachVoice() {
        voice.attach { frame -> stt.sendAudio(frame) }
    }

    // ------------------------------------------------------------- dictation

    /** Starts dictation after the screen stopped any voice turn or spoken reply. */
    fun startDictation(base: String) {
        stt.cancel()
        callbacks.onPartial("")

        val generation = state.beginDictation(base)
        callbacks.onDictationUi(true)

        // Capture starts before the key fetch; the pre-roll is flushed when the socket opens.
        if (!voice.start(gateOnSpeech = false)) {
            finishDictation(null)
            callbacks.onError("Microphone unavailable")
            return
        }

        tokens().fetch("stt") { result ->
            handler.post {
                if (disposed || !state.isDictationCurrent(generation)) return@post
                result.onSuccess { key ->
                    if (!state.acceptDictationKey(generation)) return@post
                    // Never auto-send dictation, even when "Send after a pause" is on.
                    stt.start(key, autoEndpoint = false)
                }.onFailure { e ->
                    finishDictation(null)
                    callbacks.onError(voiceKeyError(e))
                }
            }
        }
    }

    fun stopDictation() {
        if (!state.dictating || state.dictationFinalizing) return
        voice.stop()
        callbacks.onLevel(0f)
        if (!state.dictationEngineStarted) {
            // The key fetch has not finished, so there is no stream to finalize.
            finishDictation(null)
            return
        }
        if (!state.beginDictationFinish()) return
        callbacks.onDictationFinishingUi()
        handler.postDelayed(dictationFallback, DICTATION_FALLBACK_MS)
        stt.finishInput()
    }

    /** Writes a final segment (or just clears the mode) without sending anything. */
    fun finishDictation(finalText: String?) {
        if (!state.finishDictation()) return
        handler.removeCallbacks(noSpeechTimeout)
        voice.stop()
        callbacks.onLevel(0f)
        handler.removeCallbacks(dictationFallback)
        stt.cancel()
        callbacks.onDictationFinished(finalText?.let { state.mergeDictation(it.trim()) })
    }

    /** Hard stop for voice turns and lifecycle events; the composer keeps whatever text it has. */
    fun cancelDictation() {
        if (!state.cancelDictation()) return
        handler.removeCallbacks(noSpeechTimeout)
        voice.stop()
        callbacks.onLevel(0f)
        handler.removeCallbacks(dictationFallback)
        stt.cancel()
        callbacks.onDictationUi(false)
    }

    /** Dictation appends after text that was already typed when the mic was tapped. */
    fun mergeDictation(text: String): String = state.mergeDictation(text)

    /** Screen `onPause`: stop capture and finalize only when a segment may already exist. */
    fun onPauseCapture() {
        handler.removeCallbacks(noSpeechTimeout)
        if (!state.listening) return
        val hadSpeech = state.speechStarted
        state.abandonCapture()
        voice.stop()
        callbacks.onLevel(0f)
        if (hadSpeech && stt.isRunning()) {
            stt.finishInput()
        } else {
            stt.cancel()
            callbacks.onPartial("")
            callbacks.onState(AssistantState.IDLE)
        }
    }

    /** Interrupting a turn or reply (orb tap, typed message): drop capture, keep the socket. */
    fun stopCaptureForInterrupt() {
        state.abandonCapture()
        handler.removeCallbacks(noSpeechTimeout)
        voice.stop()
        callbacks.onLevel(0f)
    }

    /** Error path and `onDestroy`: drop generation, capture, callbacks, and the socket. */
    fun abort() {
        state.cancelTurn()
        handler.removeCallbacks(noSpeechTimeout)
        handler.removeCallbacks(keyRetry)
        voice.stop()
        stt.cancel()
        callbacks.onLevel(0f)
    }

    fun dispose() {
        disposed = true
        cancelDictation()
        handler.removeCallbacksAndMessages(null)
        state.abandonCapture()
        voice.stop()
        stt.cancel()
    }

    companion object {
        /** One retry of the speech-key fetch, covered by the pre-roll ring. */
        private const val KEY_RETRY_DELAY_MS = 700L
        private const val DICTATION_FALLBACK_MS = 1800L
    }
}
