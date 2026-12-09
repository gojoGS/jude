package dev.jude.assistant.conversation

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
import dev.jude.assistant.diagnostics.EventLog

/**
 * Keeps the process alive for the duration of one chat turn.
 *
 * The conversation itself is app-scoped and its SSE call is owned by the process, so leaving the
 * screen never cancelled it. Without a foreground service Android was still free to kill the
 * cached process, which dropped the socket and lost the reply. This service only carries the
 * notification; the turn remains in [dev.jude.assistant.session.AssistantSession].
 */
class TurnService : Service() {

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_NOT_STICKY

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                getString(R.string.turn_service_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.turn_service_channel_description)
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
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.turn_service_title))
            .setContentText(getString(R.string.turn_service_text))
            .setContentIntent(openApp)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "jude_turn"
        private const val NOTIFICATION_ID = 44

        /** Best effort: a background start may be refused, and the turn still runs in-process. */
        fun active(context: Context) {
            val intent = Intent(context, TurnService::class.java)
            runCatching { ContextCompat.startForegroundService(context, intent) }
                .onFailure { EventLog.add("Turn service could not start: ${it.message}") }
        }

        fun idle(context: Context) {
            runCatching { context.stopService(Intent(context, TurnService::class.java)) }
        }
    }
}
