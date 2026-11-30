package dev.jude.assistant.session

import dev.jude.assistant.voice.HandsFreeConditions
import dev.jude.assistant.voice.VoiceTurnOrigin
import kotlinx.coroutines.CoroutineScope

/** The live session values hands-free re-reads when its timer fires or playback starts. */
internal data class HandsFreeSnapshot(
    val dictating: Boolean,
    val textMode: Boolean,
    val error: Boolean,
    val busy: Boolean,
    val backendReachable: Boolean?,
    val playbackComplete: Boolean,
    val speaking: Boolean,
)

/**
 * Owns the two hands-free behaviors and every condition they depend on:
 *
 * - **Follow-ups**: when a reply has played out, [HandsFreeVoice] reopens the mic after a short
 *   settle delay, unless the user has moved on (the generation guard) or a condition fails.
 * - **Barge-in**: while the reply is playing, the local [BargeInPort] monitor listens for sustained
 *   speech; on a confirmation the reply is cancelled and the captured audio becomes the pre-roll of
 *   a normal voice turn.
 *
 * Keeping this out of [AssistantSession] keeps the session file inside its size budget; the
 * session only forwards the callback points and one boolean (the screen's resumed state).
 */
internal class HandsFreeController(
    scope: CoroutineScope,
    private val log: SessionLog,
    private val settings: SessionVoiceSettings,
    private val snapshot: () -> HandsFreeSnapshot,
    private val startTurn: (VoiceTurnOrigin, List<ByteArray>) -> Unit,
    private val cancelSpeech: () -> Unit,
    bargeInFactory: (BargeInPort.Callbacks) -> BargeInPort,
) {

    private val voice = HandsFreeVoice(
        scope = scope,
        log = log,
        conditions = ::conditions,
        startTurn = { startTurn(VoiceTurnOrigin.HANDS_FREE, emptyList()) },
    )

    private val bargeIn: BargeInPort = bargeInFactory(
        object : BargeInPort.Callbacks {
            override fun onBargeIn(preRoll: List<ByteArray>) = detectBargeIn(preRoll)
        },
    )

    /** The conversation screen's resumed state; nothing here opens the mic behind it. */
    @Volatile
    private var visible = false

    /** The reply about to stream follows a turn the user spoke. */
    fun noteVoiceTurn() = voice.noteVoiceTurn()

    /** A typed or regenerated reply ends the hands-free chain. */
    fun noteTypedTurn() = voice.noteTypedTurn()

    /** The user moved on: drop any pending reopen and stop listening over playback. */
    fun invalidate() {
        voice.invalidate()
        bargeIn.stop()
    }

    fun setConversationVisible(value: Boolean) {
        visible = value
        if (!value) invalidate()
    }

    /** TTS audio reached the speaker: listen for an interruption if hands-free allows it. */
    fun onSpeakingBegan() {
        if (!canListenOverPlayback(snapshot())) return
        bargeIn.start()
    }

    /** Hands-free must be on, the screen in front, and the assistant actually talking. */
    private fun canListenOverPlayback(current: HandsFreeSnapshot): Boolean {
        if (!settings.continuousMode() || !visible) return false
        if (current.dictating || current.textMode) return false
        return current.speaking
    }

    fun onSpeakingStopped() = bargeIn.stop()

    /** The queue drained after a complete reply; hands-free may reopen the mic. */
    fun onReplySpoken() = voice.onReplySpoken()

    private fun conditions(replyFromVoice: Boolean): HandsFreeConditions {
        val current = snapshot()
        return HandsFreeConditions(
            enabled = settings.continuousMode(),
            screenResumed = visible,
            replyFromVoice = replyFromVoice,
            dictating = current.dictating,
            textMode = current.textMode,
            readbackEnabled = settings.spokenReplies(),
            error = current.error,
            busy = current.busy,
            backendReachable = current.backendReachable,
            playbackComplete = current.playbackComplete,
        )
    }

    /**
     * Speech over playback. The reply is cut immediately and the captured audio becomes the
     * pre-roll of a normal voice turn, so the first words are not lost. No Soniox key or socket was
     * touched before this point: only the local monitor heard the user.
     */
    private fun detectBargeIn(preRoll: List<ByteArray>) {
        // Release the microphone first, whatever happens next.
        bargeIn.stop()
        if (!settings.continuousMode() || !visible) {
            log.add("Barge-in ignored: hands-free is off or the screen is away")
            return
        }
        voice.invalidate()
        cancelSpeech()
        startTurn(VoiceTurnOrigin.BARGE_IN, preRoll)
        log.add("Barge-in: reply cancelled, listening to the interruption")
    }
}
