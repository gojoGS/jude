package dev.jude.assistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Fires Jude-owned timers and alarms, even when the app is in the background or killed. */
class ReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra(EXTRA_ID, -1L)
        if (id <= 0) return
        val store = ReminderStore(context)
        val reminder = store.get(id) ?: return

        showNotification(context, reminder)

        if (reminder.kind == "alarm" && reminder.days.isNotEmpty()) {
            val next = ReminderScheduler.nextAlarmTime(
                reminder.hour,
                reminder.minute,
                reminder.days.toSet(),
                System.currentTimeMillis() + 1_000L,
            )
            val updated = reminder.copy(triggerAt = next)
            store.update(updated)
            ReminderScheduler(context).schedule(updated)
        } else {
            store.remove(id)
        }
    }

    private fun showNotification(context: Context, reminder: Reminder) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        ensureChannels(manager)

        val openApp = PendingIntent.getActivity(
            context,
            0,
            Intent(context, ConversationActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val title = if (reminder.kind == "alarm") "Alarm" else "Timer finished"
        val text = when {
            reminder.label.isNotBlank() -> reminder.label
            reminder.kind == "alarm" -> "It is ${time(reminder.triggerAt)}."
            else -> "Your timer is done."
        }

        val notification = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setCategory(Notification.CATEGORY_ALARM)
            .setAutoCancel(true)
            .setWhen(reminder.triggerAt)
            .setShowWhen(true)
            .setContentIntent(openApp)
            .build()

        manager.notify(notificationId(reminder.id), notification)
    }

    private fun ensureChannels(manager: NotificationManager) {
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val sound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Timers and alarms",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "Jude timers and alarms"
            enableVibration(true)
            setSound(
                sound,
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
        }
        manager.createNotificationChannel(channel)
    }

    private fun notificationId(id: Long): Int = (id xor (id ushr 32)).toInt()

    private fun time(timestamp: Long): String =
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timestamp))

    companion object {
        const val EXTRA_ID = "reminder_id"
        const val CHANNEL_ID = "jude_reminders"
    }
}
