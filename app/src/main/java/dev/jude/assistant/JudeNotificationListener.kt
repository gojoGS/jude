package dev.jude.assistant

import android.content.ComponentName
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.util.concurrent.locks.ReentrantLock

/**
 * Holds the notification-listener connection so [DeviceActions] can list and dismiss
 * notifications and read media sessions without copying them into a database.
 *
 * Android binds this service only after the user enables Jude in the system notification-access
 * screen. There is no runtime permission and no way for the app to grant it silently.
 */
class JudeNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        instance = this
        notifyConnectionChanged()
        EventLog.add("Notification listener connected")
    }

    override fun onListenerDisconnected() {
        if (instance === this) instance = null
        notifyConnectionChanged()
        EventLog.add("Notification listener disconnected")
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        notifyConnectionChanged()
        super.onDestroy()
    }

    companion object {
        /**
         * How long one tool call waits for the system to bind the listener after a cold start.
         * The backend gives each phone tool 8 s (`DeviceChannel.CALL_TIMEOUT_MS`), so this leaves
         * headroom for the actual notification operation and the bridge round trip.
         */
        const val CONNECT_TIMEOUT_MS = 5000L

        /** Ignore repeat rebind requests for this long; the system may still be binding. */
        private const val REBIND_THROTTLE_MS = 10_000L

        @Volatile
        private var instance: JudeNotificationListener? = null

        private val connectionLock = ReentrantLock()
        private val connectionChanged = connectionLock.newCondition()
        private val rebindLock = Any()
        private val rebindThrottle = ListenerRebindThrottle(REBIND_THROTTLE_MS * 1_000_000L)

        fun connected(): Boolean = instance != null

        /**
         * Wait until the system binds the listener, up to [timeoutMs]. Blocking, so call it only
         * from a worker thread.
         */
        fun awaitConnection(timeoutMs: Long): Boolean {
            if (instance != null) return true
            val deadline = ListenerConnectDeadline(timeoutMs)
            connectionLock.lock()
            try {
                while (instance == null) {
                    val remaining = deadline.remainingNanos()
                    if (remaining <= 0L) return false
                    connectionChanged.awaitNanos(remaining)
                }
                return true
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                return instance != null
            } finally {
                connectionLock.unlock()
            }
        }

        /**
         * True when the listener is connected. If access is granted but the system has not bound it
         * yet, requests one rebind and waits up to [timeoutMs] for onListenerConnected. Never
         * requests a rebind when already connected, and never requests another while the previous
         * one is still within the throttle window, so a pending bind is not reset by tool calls.
         */
        fun ensureConnected(context: Context, timeoutMs: Long = CONNECT_TIMEOUT_MS): Boolean {
            if (instance != null) return true
            rebind(context)
            return awaitConnection(timeoutMs)
        }

        private fun notifyConnectionChanged() {
            connectionLock.lock()
            try {
                connectionChanged.signalAll()
            } finally {
                connectionLock.unlock()
            }
        }

        /** Null when access is missing or the system has not bound the listener yet. */
        fun activeNotifications(): List<StatusBarNotification>? {
            val service = instance ?: return null
            return try {
                service.activeNotifications?.toList()
            } catch (e: SecurityException) {
                null
            } catch (e: Exception) {
                null
            }
        }

        /** True only when the service is bound and the system accepted the cancel. */
        fun cancelNotification(key: String): Boolean {
            val service = instance ?: return false
            return try {
                service.cancelNotification(key)
                true
            } catch (e: Exception) {
                false
            }
        }

        /**
         * Ask the system to bind the listener again. Needed after access is granted through adb or
         * system Settings, where the grant does not always bind an already-running process.
         * Requests are throttled: while one is recent the system may still be binding, so a repeat
         * would only reset or delay it.
         */
        fun rebind(context: Context) {
            synchronized(rebindLock) {
                if (!rebindThrottle.canRequest()) return
                rebindThrottle.markRequested()
            }
            val component = ComponentName(context.applicationContext, JudeNotificationListener::class.java)
            try {
                NotificationListenerService.requestRebind(component)
                EventLog.add("Requested notification listener rebind")
            } catch (e: Exception) {
                EventLog.add("Notification listener rebind failed: ${e.message}")
            }
        }
    }
}
