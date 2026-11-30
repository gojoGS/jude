package dev.jude.assistant.platform

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.os.Looper
import android.provider.Telephony
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import dev.jude.assistant.BuildConfig
import dev.jude.assistant.actions.SmsInbox
import dev.jude.assistant.actions.SmsMessage
import dev.jude.assistant.actions.SmsMessageStore
import dev.jude.assistant.automation.AutomationEngine
import dev.jude.assistant.diagnostics.EventLog
import dev.jude.assistant.voice.ListenerConnection
import dev.jude.assistant.voice.ListenerRebindThrottle

/**
 * Holds the notification-listener connection so [DeviceActions] can list and dismiss
 * notifications and read media sessions without copying them into a database.
 *
 * It also copies texts from the default SMS app's notifications into [SmsMessageStore], which is
 * the only SMS inbox access that needs no READ_SMS permission and no default-SMS-app role.
 *
 * Android binds this service only after the user enables Jude in the system notification-access
 * screen. There is no runtime permission and no way for the app to grant it silently.
 */
class JudeNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        instance = this
        connection.onConnected()
        EventLog.add("Notification listener connected")
        // Active MessagingStyle notifications carry recent messages, so the inbox is useful at once.
        seedActiveSms()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        forwardToAutomations(sbn)
        if (!isSmsPackage(sbn.packageName)) return
        val messages = smsMessages(sbn)
        if (messages.isEmpty()) return
        // Only the adb seam may collapse reposts; the real SMS app keeps stable timestamps.
        SmsMessageStore.addAll(
            this,
            messages,
            collapseReposts = collapseRepostsFor(sbn.packageName),
        )
    }

    /**
     * Hands the post to the automation engine. The engine ignores Jude's own package, so an
     * automation's notification can never match its own trigger. The listener is the only place
     * that sees every app's posts, so notification triggers work with the backend down.
     */
    private fun forwardToAutomations(sbn: StatusBarNotification) {
        if (sbn.packageName == packageName) return
        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val body = (
            extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
                ?: extras.getCharSequence(Notification.EXTRA_TEXT)
            )?.toString().orEmpty()
        AutomationEngine(this).onNotification(sbn.packageName, title, body)
    }

    /** Copies what is on screen now, so a fresh install does not start with an empty inbox. */
    private fun seedActiveSms() {
        val active = try {
            activeNotifications?.toList()
        } catch (e: Exception) {
            null
        } ?: return
        for (notification in active) {
            if (isSmsPackage(notification.packageName)) {
                val messages = smsMessages(notification)
                if (messages.isNotEmpty()) {
                    SmsMessageStore.addAll(
                        this,
                        messages,
                        collapseReposts = collapseRepostsFor(notification.packageName),
                    )
                }
            }
        }
    }

    /**
     * Only the debug adb seam may collapse a repost that carries a fresh timestamp. Real SMS
     * notifications keep stable per-message timestamps, so normal posts and seeds stay exact.
     */
    private fun collapseRepostsFor(packageName: String): Boolean =
        BuildConfig.DEBUG && packageName == SHELL_TEST_PACKAGE

    /**
     * Production accepts only the default SMS app, never WhatsApp, Telegram, or another messenger.
     * Debug also accepts `com.android.shell` so `adb shell cmd notification post -S messaging`
     * can exercise this exact extraction path; that package cannot post a MessagingStyle
     * notification on a production build, and the check is compiled out of release behavior.
     */
    private fun isSmsPackage(packageName: String): Boolean {
        if (BuildConfig.DEBUG && packageName == SHELL_TEST_PACKAGE) return true
        return try {
            packageName == Telephony.Sms.getDefaultSmsPackage(this)
        } catch (e: Exception) {
            false
        }
    }

    /** Sender, body, and time for every incoming message in a MessagingStyle notification. */
    private fun smsMessages(notification: StatusBarNotification): List<SmsMessage> {
        // The framework extractor is hidden from the public SDK; AndroidX reads the same extras.
        val style = try {
            NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification.notification)
        } catch (e: Exception) {
            null
        } ?: return emptyList()
        val fallbackSender = style.conversationTitle?.toString()?.takeIf { it.isNotBlank() }
            ?: notification.notification.extras
                ?.getCharSequence(Notification.EXTRA_TITLE)
                ?.toString()
                ?.takeIf { it.isNotBlank() }
        return buildList {
            for (message in style.messages) {
                // A null person marks the user's own reply in MessagingStyle, not an incoming text.
                val person = message.person ?: continue
                val from = person.name?.toString()?.takeIf { it.isNotBlank() } ?: fallbackSender
                val at = if (message.timestamp > 0L) message.timestamp else notification.postTime
                SmsInbox.message(from, message.text?.toString(), at)?.let { add(it) }
            }
        }
    }

    override fun onListenerDisconnected() {
        if (instance === this) {
            instance = null
            connection.onDisconnected()
        }
        EventLog.add("Notification listener disconnected")
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
            connection.onDisconnected()
        }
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

        /** Debug-only test seam for adb-posted MessagingStyle notifications. */
        private const val SHELL_TEST_PACKAGE = "com.android.shell"

        @Volatile
        private var instance: JudeNotificationListener? = null

        private val connection = ListenerConnection()
        private val rebindLock = Any()
        private val rebindThrottle = ListenerRebindThrottle(REBIND_THROTTLE_MS * 1_000_000L)

        fun connected(): Boolean = instance != null

        /**
         * Re-reads the active SMS notifications on demand, so `read_sms` includes messages that
         * arrived before the listener's last connect. No-op when the listener is not bound.
         */
        fun seedSmsNow(): Boolean {
            val service = instance ?: return false
            service.seedActiveSms()
            return true
        }

        /**
         * Wait until the system binds the listener, up to [timeoutMs]. Delegates to
         * [ListenerConnection], which wakes on the listener callbacks instead of polling.
         */
        private fun awaitConnection(timeoutMs: Long): Boolean {
            val wait = connection.await(timeoutMs)
            return wait == ListenerConnection.Wait.READY && instance != null
        }

        /**
         * True when the listener is connected. If access is granted but the system has not bound it
         * yet, requests one rebind and waits up to [timeoutMs] for onListenerConnected. Never
         * requests a rebind when already connected, and never requests another while the previous
         * one is still within the throttle window, so a pending bind is not reset by tool calls.
         *
         * Blocks, so the device-action worker is the only allowed caller: [DeviceActionClient]
         * runs every tool handler on its single-thread executor. Calling it on the main thread
         * throws in debug builds and returns false in release builds.
         */
        fun ensureConnected(context: Context, timeoutMs: Long = CONNECT_TIMEOUT_MS): Boolean {
            if (!ListenerConnection.callerAllowed(Looper.myLooper() == Looper.getMainLooper())) {
                val message = "JudeNotificationListener.ensureConnected blocks its caller; " +
                    "run it on the device-action worker, never on the main thread."
                if (BuildConfig.DEBUG) throw IllegalStateException(message)
                EventLog.add(message)
                return false
            }
            if (instance != null) return true
            rebind(context)
            return awaitConnection(timeoutMs)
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
