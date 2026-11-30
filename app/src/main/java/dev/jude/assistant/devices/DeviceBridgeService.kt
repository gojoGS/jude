package dev.jude.assistant.devices

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import androidx.core.content.ContextCompat
import dev.jude.assistant.R
import dev.jude.assistant.actions.ActionSettings
import dev.jude.assistant.backend.BackendConfig
import dev.jude.assistant.backend.BackendConnection
import dev.jude.assistant.conversation.ConversationLaunch
import dev.jude.assistant.diagnostics.EventLog


/**
 * Hosts the device-action SSE bridge independently of the conversation screen.
 *
 * The service starts while Jude is visible and keeps running when the screen turns off, the user
 * leaves the app, or the process is restarted. It is a `specialUse` foreground service because it
 * maintains a user-initiated connection to the user's own backend; `dataSync` would be capped at six
 * hours, and `microphone` may not start from BOOT_COMPLETED.
 */
class DeviceBridgeService : Service() {

    private var client: DeviceActionClient? = null
    private var activeConnection: BackendConnection? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        val connection = BackendConfig(this).connection
        if (!connection.isConfigured) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!ActionSettings.actionsEnabled(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (client == null || activeConnection?.token != connection.token) {
            client?.stop()
            activeConnection = connection
            client = DeviceActionClient(applicationContext, connection).also { it.start() }
            EventLog.add("Device bridge service started")
        }
        return START_STICKY
    }

    override fun onDestroy() {
        client?.stop()
        client = null
        activeConnection = null
        EventLog.add("Device bridge service stopped")
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "Background actions",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Keeps Jude ready to act while the app is in the background"
                setShowBadge(false)
            },
        )
    }

    private fun buildNotification(): Notification {
        val openApp = PendingIntent.getActivity(
            this,
            0,
            ConversationLaunch.intent(this),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this,
            1,
            Intent(this, DeviceBridgeService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Jude")
            .setContentText("Ready for actions")
            .setContentIntent(openApp)
            .setOngoing(true)
            .setShowWhen(false)
            .addAction(R.drawable.ic_stop, "Stop", stop)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "jude_bridge"
        private const val NOTIFICATION_ID = 41
        const val ACTION_START = "dev.jude.assistant.action.START_BRIDGE"
        const val ACTION_STOP = "dev.jude.assistant.action.STOP_BRIDGE"

        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, DeviceBridgeService::class.java).setAction(ACTION_START),
                )
            } catch (expected: Exception) {
                EventLog.add("Could not start bridge service: ${expected.javaClass.simpleName}: ${expected.message}")
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, DeviceBridgeService::class.java))
        }
    }
}
