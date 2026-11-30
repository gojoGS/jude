package dev.jude.assistant.voice

/**
 * Every precondition for a hands-free follow-up, as plain values.
 *
 * The session builds it from live state when a reply has finished playing; [blockReason] names the
 * first condition that fails, so the decision is logged without a user-facing message. Keeping it
 * pure means the whole truth table is pinned by JUnit.
 */
internal data class HandsFreeConditions(
    /** The opt-in setting. */
    val enabled: Boolean,
    /** The conversation screen is resumed; a backgrounded app never opens the mic by itself. */
    val screenResumed: Boolean,
    /** The turn that produced this reply came from speech, not from the composer or regenerate. */
    val replyFromVoice: Boolean,
    val dictating: Boolean,
    val textMode: Boolean,
    /** Readback still on: a reply turned silent mid-playback is not followed by a hidden mic. */
    val readbackEnabled: Boolean,
    /** The session shows an error (or is offline-blocked). */
    val error: Boolean,
    /** A turn, reply, or another spoken sentence is still in flight. */
    val busy: Boolean,
    /** Probed `/health`; null means not probed yet, which does not block. */
    val backendReachable: Boolean?,
    /** The speech queue drained; nothing is still playing or queued. */
    val playbackComplete: Boolean,
) {

    /** Null when the mic may reopen; otherwise the first reason it must stay closed. */
    fun blockReason(): String? = when {
        !enabled -> "hands-free is off"
        !screenResumed -> "the conversation screen is not resumed"
        !replyFromVoice -> "the reply did not follow a voice turn"
        dictating -> "dictation is active"
        textMode -> "text mode is active"
        !readbackEnabled -> "readback is off"
        error -> "the session is in an error state"
        busy -> "the session is busy"
        backendReachable == false -> "the backend is unreachable"
        !playbackComplete -> "the reply is still playing"
        else -> null
    }
}
