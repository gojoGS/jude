package dev.jude.assistant

import android.content.ComponentName
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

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
        EventLog.add("Notification listener connected")
    }

    override fun onListenerDisconnected() {
        if (instance === this) instance = null
        EventLog.add("Notification listener disconnected")
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    companion object {
        @Volatile
        private var instance: JudeNotificationListener? = null

        fun connected(): Boolean = instance != null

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
         */
        fun rebind(context: Context) {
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
