package dev.jude.assistant.voice

/**
 * Throttles notification-listener rebind requests. Pure so the interval bookkeeping can be unit
 * tested without Android; [nowNanos] is injectable for tests. Callers guard it with a lock.
 */
internal class ListenerRebindThrottle(
    private val intervalNanos: Long,
    private val nowNanos: () -> Long = System::nanoTime,
) {
    private var lastRequestNanos: Long? = null

    /** True when no rebind has been requested yet, or the last one is at least one interval old. */
    fun canRequest(): Boolean {
        val last = lastRequestNanos ?: return true
        return nowNanos() - last >= intervalNanos
    }

    fun markRequested() {
        lastRequestNanos = nowNanos()
    }
}
