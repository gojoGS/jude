package dev.jude.assistant.voice

/**
 * Bounded wait budget for the notification listener to connect. Pure so the timeout bookkeeping
 * can be unit tested without Android; [nowNanos] is injectable for tests.
 */
internal class ListenerConnectDeadline(
    timeoutMs: Long,
    private val nowNanos: () -> Long = System::nanoTime,
) {
    private val endNanos = nowNanos() + timeoutMs.coerceAtLeast(0L) * NANOS_PER_MILLI

    /** Nanoseconds left, zero once the budget is spent. */
    fun remainingNanos(): Long = (endNanos - nowNanos()).coerceAtLeast(0L)

    private companion object {
        const val NANOS_PER_MILLI = 1_000_000L
    }
}
