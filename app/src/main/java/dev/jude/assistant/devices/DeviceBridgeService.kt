package dev.jude.assistant.devices

import android.app.ForegroundServiceStartNotAllowedException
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update


/** The bridge's state in this process, for Settings and `device_status`. */
data class BridgeState(
    val running: Boolean = false,
    val connected: Boolean = false,
    val lastStartFailure: String? = null,
)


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
        mutableState.update { it.copy(running = true, connected = false) }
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
            client = DeviceActionClient(
                applicationContext,
                connection,
                onConnectionChanged = { connected ->
                    mutableState.update { it.copy(connected = connected) }
                },
            ).also { it.start() }
            EventLog.add("Device bridge service started")
        }
        return START_STICKY
    }

    override fun onDestroy() {
        client?.stop()
        client = null
        activeConnection = null
        mutableState.update {
            BridgeState(running = false, lastStartFailure = it.lastStartFailure)
        }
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

        private val mutableState = MutableStateFlow(BridgeState())

        /** The service lives in this process, so screens can read its state without an instance. */
        val state: StateFlow<BridgeState> = mutableState.asStateFlow()

        /**
         * Starts the bridge and reports whether Android accepted the start.
         *
         * Android 12+ refuses a foreground-service start from a background process unless the
         * caller has an exemption. A refusal is recorded instead of thrown: the caller decides
         * whether to surface it, and the next foreground resume retries.
         */
        fun start(context: Context): Boolean {
            val intent = Intent(context, DeviceBridgeService::class.java).setAction(ACTION_START)
            return try {
                ContextCompat.startForegroundService(context, intent)
                mutableState.update { it.copy(lastStartFailure = null) }
                true
            } catch (error: ForegroundServiceStartNotAllowedException) {
                refused(error, "Android blocked the background start")
            } catch (error: SecurityException) {
                refused(error, "Android refused the start")
            }
        }

        private fun refused(error: Throwable, reason: String): Boolean {
            mutableState.update { it.copy(lastStartFailure = reason) }
            EventLog.add(
                "Could not start bridge service: ${error.javaClass.simpleName}: ${error.message}",
            )
            return false
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, DeviceBridgeService::class.java))
        }
    }
}
