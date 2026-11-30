package dev.jude.assistant.voice

/**
 * Who opened the microphone. It only changes the waiting-for-speech timeout and whether a silent
 * turn raises the usual "nothing heard" notice; capture, the VAD gate, the pre-roll and the Soniox
 * key fetch are the same for every origin.
 */
internal enum class VoiceTurnOrigin {
    /** The orb was tapped. A silent tap is worth telling the user about. */
    TAP,

    /** Hands-free reopened the mic after a spoken reply. */
    HANDS_FREE,

    /** The user spoke over playback, so speech is already confirmed locally. */
    BARGE_IN,
}

/** A tap may wait 15 s for speech; a hands-free or barge-in turn closes after 8 s. */
internal fun gateTimeoutMs(origin: VoiceTurnOrigin): Long =
    if (origin == VoiceTurnOrigin.TAP) TAP_GATE_TIMEOUT_MS else HANDS_FREE_GATE_TIMEOUT_MS

/** The original push-to-talk wait, kept so a tapped turn behaves exactly as before. */
internal const val TAP_GATE_TIMEOUT_MS = 15_000L

/**
 * Eight seconds is long enough to start a follow-up sentence and short enough that a forgotten
 * hands-free mic does not hold the microphone (and the mic indicator) open.
 */
internal const val HANDS_FREE_GATE_TIMEOUT_MS = 8_000L
