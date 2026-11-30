package dev.jude.assistant.voice

import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock

/**
 * Connection state behind [JudeNotificationListener] with a bounded, event-driven wait.
 *
 * Pure: no Android types and an injectable clock, so [await] and the thread contract are unit
 * tested on the JVM. The listener signals [onConnected] and [onDisconnected] from its lifecycle
 * callbacks; the device-action worker waits in [await].
 */
internal class ListenerConnection(
    private val nowNanos: () -> Long = System::nanoTime,
) {
    enum class Wait {
        /** The listener connected before the budget ran out. */
        READY,

        /** The budget ran out while the listener was still unbound. */
        TIMED_OUT,

        /** The caller was interrupted; the interrupt flag has been restored. */
        INTERRUPTED,
    }

    private val lock = ReentrantLock()
    private val changed = lock.newCondition()

    @Volatile
    private var connected = false

    fun isConnected(): Boolean = connected

    fun onConnected() = signal(true)

    fun onDisconnected() = signal(false)

    /**
     * Blocks until [onConnected] runs, [timeoutMs] elapses, or the thread is interrupted. Wakes
     * on the condition rather than polling: a disconnect only re-arms the wait for the rest of the
     * same budget, so a flapping listener never extends the total wait.
     */
    fun await(timeoutMs: Long): Wait {
        if (connected) return Wait.READY
        val deadline = ListenerConnectDeadline(timeoutMs, nowNanos)
        lock.lock()
        try {
            while (!connected) {
                val remaining = deadline.remainingNanos()
                if (remaining <= 0L) return if (connected) Wait.READY else Wait.TIMED_OUT
                try {
                    changed.await(remaining, TimeUnit.NANOSECONDS)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return if (connected) Wait.READY else Wait.INTERRUPTED
                }
            }
            return Wait.READY
        } finally {
            lock.unlock()
        }
    }

    private fun signal(value: Boolean) {
        lock.lock()
        try {
            connected = value
            changed.signalAll()
        } finally {
            lock.unlock()
        }
    }

    companion object {
        /**
         * Pure decision for the thread contract: [await] blocks, so it may run only on the
         * device-action worker. [isMainThread] is passed in so this stays Android-free and
         * testable; callers read `Looper` themselves.
         */
        fun callerAllowed(isMainThread: Boolean): Boolean = !isMainThread
    }
}
