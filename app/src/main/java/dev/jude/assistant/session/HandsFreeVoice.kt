package dev.jude.assistant.session

import dev.jude.assistant.voice.HandsFreeConditions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Hands-free follow-ups: after a reply has been spoken, reopen the mic so the user can ask again
 * without a tap.
 *
 * The reopen is scheduled a fraction of a second later so the speaker's last frames decay before
 * the microphone opens. Every point where the user moves on (tap, cancel, error, dictation, a
 * typed turn, a conversation switch, the screen pausing, readback turning off) bumps [generation];
 * a scheduled reopen that finds a newer generation does nothing. The conditions themselves live in
 * [HandsFreeConditions] and are re-read when the timer fires, never trusted from schedule time.
 */
internal class HandsFreeVoice(
    private val scope: CoroutineScope,
    private val log: SessionLog,
    private val conditions: (replyFromVoice: Boolean) -> HandsFreeConditions,
    /** Opens the mic through the normal [VoicePort.startTurn] path. */
    private val startTurn: () -> Unit,
) {

    private var generation = 0
    private var fromVoice = false

    /** The reply that is about to stream follows a turn the user spoke. */
    fun noteVoiceTurn() {
        fromVoice = true
    }

    /** A typed or regenerated turn owns the next reply; hands-free must not continue the chain. */
    fun noteTypedTurn() {
        fromVoice = false
        generation++
    }

    /** The user moved on: any pending reopen is stale from now on. */
    fun invalidate() {
        generation++
    }

    /** Called once the speech queue drained after a complete reply. */
    fun onReplySpoken() {
        val ticket = generation
        scope.launch {
            delay(REOPEN_DELAY_MS)
            if (ticket != generation) {
                log.add("Hands-free: reopen dropped, the user moved on")
                return@launch
            }
            val reason = conditions(fromVoice).blockReason()
            if (reason != null) {
                log.add("Hands-free: mic stays closed ($reason)")
                return@launch
            }
            startTurn()
            log.add("Hands-free: mic reopened for a follow-up")
        }
    }

    companion object {
        /**
         * 300 ms after the TTS engine reports the last frame played: enough for the speaker tail
         * and the room to settle, short enough that a follow-up still feels immediate.
         */
        internal const val REOPEN_DELAY_MS = 300L
    }
}
