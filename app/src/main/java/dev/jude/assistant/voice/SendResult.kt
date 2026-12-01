package dev.jude.assistant.voice

/**
 * What the STT sink did with one captured frame.
 *
 * Capture runs on its own thread at ~31 frames per second, while an endpoint or a finalize closes
 * the socket on OkHttp's reader thread. A frame that lands after that close carries no new speech:
 * the turn already has its segment, so [Closed] lets capture stop without recording a failure.
 * Only a stream that still considers itself open when it refuses the frame is [Failed].
 */
enum class SendResult {
    /** The frame is queued on an open socket. */
    Sent,

    /** The stream ended before this frame; drop it and stop capture quietly. */
    Closed,

    /** An open stream refused the frame; the capture reports it as a lost turn. */
    Failed,
}
