package dev.jude.assistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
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
        when (ReminderActions.parse(intent.action)) {
            ReminderActions.Action.DISMISS -> dismiss(context, id)
            ReminderActions.Action.SNOOZE -> snooze(context, id, intent)
            null -> fire(context, id)
        }
    }

    private fun fire(context: Context, id: Long) {
        val store = ReminderStore(context)
        val reminder = store.get(id) ?: return

        showNotification(context, reminder)
        // Diagnostics and the background self-test read this line back.
        EventLog.add("${reminderFiredEvent(reminder.id)} (${reminder.kind})")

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

    /** Only the notification is cleared; a repeating alarm has already been re-armed. */
    private fun dismiss(context: Context, id: Long) {
        manager(context)?.cancel(notificationId(id))
    }

    /**
     * Re-arms the reminder ten minutes from now. A one-shot reminder was removed when it fired, so
     * it is rebuilt from the action extras with the same id: `list_reminders` keeps showing it and
     * `cancel_reminder` still finds it. If the notification is already gone (the reminder was
     * cancelled or dismissed), a stale action must not resurrect it.
     */
    private fun snooze(context: Context, id: Long, intent: Intent) {
        val notifications = manager(context) ?: return
        if (notifications.activeNotifications.none { it.id == notificationId(id) }) return
        notifications.cancel(notificationId(id))

        val store = ReminderStore(context)
        val now = System.currentTimeMillis()
        val stored = store.get(id)
        val snoozed = stored?.let { ReminderActions.snoozed(it, now) }
            ?: restored(id, intent, now)
            ?: return
        if (stored == null) store.add(snoozed) else store.update(snoozed)
        ReminderScheduler(context).schedule(snoozed)
    }

    private fun restored(id: Long, intent: Intent, now: Long): Reminder? {
        val kind = intent.getStringExtra(EXTRA_KIND) ?: return null
        if (kind != "timer" && kind != "alarm") return null
        return Reminder(
            id = id,
            kind = kind,
            triggerAt = ReminderActions.snoozeAt(now),
            label = intent.getStringExtra(EXTRA_LABEL).orEmpty(),
            createdAt = now,
        )
    }

    private fun showNotification(context: Context, reminder: Reminder) {
        val manager = manager(context) ?: return
        ensureChannels(manager)

        val title = if (reminder.kind == "alarm") "Alarm" else "Timer finished"
        val text = when {
            reminder.label.isNotBlank() -> reminder.label
            reminder.kind == "alarm" -> "It is ${time(reminder.triggerAt)}."
            else -> "Your timer is done."
        }

        val open = PendingIntent.getActivity(
            context,
            ReminderActions.activityRequestCode(reminder.id),
            alarmIntent(context, reminder),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val builder = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setCategory(Notification.CATEGORY_ALARM)
            // The actions must clear the notification; auto-cancel on a tap would make snooze
            // look like it did nothing because the notification would already be gone.
            .setAutoCancel(false)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setWhen(reminder.triggerAt)
            .setShowWhen(true)
            .setContentIntent(open)
            .addAction(action(context, reminder, ReminderActions.Action.DISMISS, "Dismiss"))
            .addAction(
                action(
                    context,
                    reminder,
                    ReminderActions.Action.SNOOZE,
                    "Snooze ${ReminderActions.SNOOZE_MINUTES} min",
                ),
            )

        // Android 14+ gates full-screen intents on a special app access. Without it the
        // notification is the fallback; Action permissions links to the system grant.
        if (manager.canUseFullScreenIntent()) {
            builder.setFullScreenIntent(open, true)
        }

        manager.notify(notificationId(reminder.id), builder.build())
    }

    private fun action(
        context: Context,
        reminder: Reminder,
        action: ReminderActions.Action,
        title: String,
    ): Notification.Action {
        val intent = Intent(context, ReminderReceiver::class.java).apply {
            this.action = action.extra
            putExtra(EXTRA_ID, reminder.id)
            putExtra(EXTRA_KIND, reminder.kind)
            putExtra(EXTRA_LABEL, reminder.label)
        }
        val pending = PendingIntent.getBroadcast(
            context,
            action.requestCode(reminder.id),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val icon = if (action == ReminderActions.Action.DISMISS) {
            R.drawable.ic_reminder_dismiss
        } else {
            R.drawable.ic_notification
        }
        return Notification.Action.Builder(Icon.createWithResource(context, icon), title, pending)
            .build()
    }

    private fun alarmIntent(context: Context, reminder: Reminder): Intent =
        Intent(context, AlarmActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(EXTRA_ID, reminder.id)
            .putExtra(EXTRA_KIND, reminder.kind)
            .putExtra(EXTRA_LABEL, reminder.label)
            .putExtra(EXTRA_TRIGGER_AT, reminder.triggerAt)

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
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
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

    private fun manager(context: Context): NotificationManager? =
        context.getSystemService(NotificationManager::class.java)

    private fun time(timestamp: Long): String =
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timestamp))

    companion object {
        const val EXTRA_ID = "reminder_id"
        const val EXTRA_KIND = "reminder_kind"
        const val EXTRA_LABEL = "reminder_label"
        const val EXTRA_TRIGGER_AT = "reminder_trigger_at"
        const val CHANNEL_ID = "jude_reminders"

        fun notificationId(id: Long): Int = (id xor (id ushr 32)).toInt()
    }
}
