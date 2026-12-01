package dev.jude.assistant.voice

import dev.jude.assistant.backend.KeyRequestException

/**
 * Pure bookkeeping for the microphone turn and for dictation.
 *
 * It owns the flags and generations that decide whether a late callback is still allowed to act:
 * [voiceTurn] invalidates a speech-key fetch from an abandoned turn, and [dictationGeneration]
 * does the same for the dictation key fetch. No Android types live here, so the invalidation
 * points are pinned by plain JUnit tests; [VoiceTurnController] is the thin wrapper that drives
 * capture and the Soniox socket.
 */
internal class VoiceTurnState {

    var listening = false
        private set
    var paused = false
        private set

    /** True once capture opened the gate for this turn (VAD or immediately when the gate is off). */
    var speechStarted = false
        private set

    /** Bumped per voice turn so a late key fetch can never touch a newer turn. */
    var voiceTurn = 0
        private set

    var dictating = false
        private set
    var dictationFinalizing = false
        private set
    var dictationEngineStarted = false
        private set
    var dictationGeneration = 0
        private set
    var dictationBase = ""
        private set

    /** Starts a fresh turn and returns the generation its key fetch must carry. */
    fun beginTurn(): Int {
        paused = false
        listening = true
        speechStarted = false
        return ++voiceTurn
    }

    /** The VAD gate opened (or the gate is off). Only the first call per turn wins. */
    fun markSpeechDetected(): Boolean {
        if (!listening || speechStarted) return false
        speechStarted = true
        return true
    }

    /** A key result is only usable by the same, still-active turn. */
    fun isTurnCurrent(turn: Int): Boolean =
        turn == voiceTurn && listening && speechStarted

    /** The final key retry failed: the turn is lost. */
    fun failTurn() {
        listening = false
        speechStarted = false
    }

    /**
     * Push-to-talk release. Returns whether speech had started, which decides between finalizing
     * the socket and dropping it. The generation bump invalidates any in-flight key fetch.
     */
    fun finishCapture(): Boolean {
        paused = false
        listening = false
        val hadSpeech = speechStarted
        speechStarted = false
        voiceTurn++
        return hadSpeech
    }

    /** Lifecycle stop: capture ends, but no new generation is minted (there is no new turn). */
    fun abandonCapture() {
        paused = false
        listening = false
        speechStarted = false
    }

    /** Cancels a turn that has not reached the socket yet. */
    fun cancelTurn() {
        abandonCapture()
        voiceTurn++
    }

    fun pause(): Boolean {
        if (!listening || paused) return false
        paused = true
        return true
    }

    fun resume(): Boolean {
        if (!listening || !paused) return false
        paused = false
        return true
    }

    fun resetSpeechStarted() {
        speechStarted = false
    }

    fun beginDictation(base: String): Int {
        dictating = true
        dictationFinalizing = false
        dictationEngineStarted = false
        dictationBase = base
        return ++dictationGeneration
    }

    fun isDictationCurrent(generation: Int): Boolean =
        dictating && generation == dictationGeneration

    /** The key arrived for the live dictation; mark the socket as started. */
    fun acceptDictationKey(generation: Int): Boolean {
        if (!isDictationCurrent(generation)) return false
        dictationEngineStarted = true
        return true
    }

    /** Returns false when there is nothing to stop, or a finalize is already waiting. */
    fun beginDictationFinish(): Boolean {
        if (!dictating || dictationFinalizing) return false
        dictationFinalizing = true
        return true
    }

    /** Ends dictation and invalidates its in-flight key fetch. Returns false when idle. */
    fun finishDictation(): Boolean {
        if (!dictating) return false
        dictating = false
        dictationFinalizing = false
        dictationEngineStarted = false
        dictationGeneration++
        return true
    }

    fun cancelDictation(): Boolean = finishDictation()

    /** Dictation appends after text that was already typed when the mic was tapped. */
    fun mergeDictation(text: String): String {
        if (text.isBlank()) return dictationBase
        if (dictationBase.isBlank()) return text
        return if (dictationBase.last().isWhitespace()) dictationBase + text else "$dictationBase $text"
    }
}

/**
 * A rejected key request means the backend is up and unhappy; a transport failure usually means
 * the server or Tailscale is down. Neither should surface as a raw OkHttp message.
 */
internal fun voiceKeyError(e: Throwable): String =
    if (e is KeyRequestException) {
        "Voice key failed: ${e.message}"
    } else {
        "Server offline — check the backend and Tailscale"
    }
