package dev.jude.assistant.voice

/**
 * The self-hearing guard for barge-in: decides when speech over playback is really the user and not
 * the assistant's own voice leaking into the microphone.
 *
 * Three rules, in order:
 * 1. The first [GUARD_MS] of playback are ignored: that is when the TTS audio has just reached the
 *    speaker and the echo path is loudest.
 * 2. Speech must be *sustained*: [SUSTAINED_FRAMES] consecutive VAD-positive frames (~300 ms). A
 *    cough or a single echo-tinged frame never opens the STT session.
 * 3. Without the system echo canceller the bars are raised: Silero runs in aggressive mode and the
 *    streak must be longer. The feature stays on; the user turns hands-free off to disable it.
 *
 * Pure and Android-free, so the guard is pinned by plain JUnit.
 */
internal class BargeInGate(aecAvailable: Boolean) {

    /** Whether the platform echo canceller is actually attached; the VAD mode follows it. */
    val hasEchoCanceller: Boolean = aecAvailable

    private val requiredFrames =
        if (aecAvailable) SUSTAINED_FRAMES else SUSTAINED_FRAMES_WITHOUT_AEC

    private var speechFrames = 0
    private var confirmed = false

    /** True once the gate has fired; it never fires twice for one playback. */
    val fired: Boolean get() = confirmed

    /**
     * How many trailing frames belong to the utterance: the confirmed streak plus a short margin
     * for its onset. Everything older is playback bleed and must not reach the transcript.
     */
    val keepFrames: Int get() = requiredFrames + PRE_ROLL_MARGIN_FRAMES

    /**
     * One VAD result for one 32 ms frame, with the time since playback started.
     * Returns true exactly once, on the frame that completes the streak.
     */
    fun onFrame(isSpeech: Boolean, sincePlaybackMs: Long): Boolean {
        if (confirmed) return false
        if (sincePlaybackMs < GUARD_MS) {
            // Still the assistant's own onset; even a speech frame here is not evidence.
            return false
        }
        if (!isSpeech) {
            speechFrames = 0
            return false
        }
        speechFrames++
        if (speechFrames < requiredFrames) return false
        confirmed = true
        return true
    }

    companion object {
        /** Ignore the first 400 ms after the audio starts, when playback onset bleeds into the mic. */
        internal const val GUARD_MS = 400L

        /** 512 samples at 16 kHz is 32 ms. */
        internal const val FRAME_MS = 32L

        /** ~320 ms of speech with echo cancellation. */
        internal const val SUSTAINED_FRAMES = 10

        /** ~512 ms of speech when the device has no usable echo canceller. */
        internal const val SUSTAINED_FRAMES_WITHOUT_AEC = 16

        /** ~190 ms of margin so the pre-roll includes the first syllable of the interruption. */
        internal const val PRE_ROLL_MARGIN_FRAMES = 6
    }
}
