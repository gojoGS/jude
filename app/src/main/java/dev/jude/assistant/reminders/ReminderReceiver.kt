package dev.jude.assistant.reminders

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
import dev.jude.assistant.R
import dev.jude.assistant.conversation.ConversationLaunch
import dev.jude.assistant.diagnostics.EventLog
import dev.jude.assistant.diagnostics.reminderFiredEvent
import java.text.SimpleDateFormat
import java.time.ZoneId
import java.util.Date
import java.util.Locale

/** Fires Jude-owned timers, alarms, and reminders, even with the app backgrounded or killed. */
class ReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra(EXTRA_ID, -1L)
        if (id <= 0) return
        when (ReminderActions.parse(intent.action)) {
            ReminderActions.Action.DONE -> done(context, id)
            ReminderActions.Action.SNOOZE -> snooze(context, id, intent)
            null -> fire(context, id)
        }
    }

    private fun fire(context: Context, id: Long) {
        val store = ReminderStore(context)
        val reminder = store.get(id) ?: return
        if (reminder.done) return

        showNotification(context, reminder)
        // Diagnostics and the background self-test read this line back.
        EventLog.add("${reminderFiredEvent(reminder.id)} (${reminder.kind})")

        // A finished timer has no Done state, so drop the row as before; keeping it would leave an
        // invisible, never-scheduled entry behind for every timer that ever ran.
        if (reminder.kind == ReminderLogic.KIND_TIMER) {
            store.remove(id)
            return
        }

        val now = System.currentTimeMillis()
        val after = ReminderLogic.afterFiring(reminder, now, ZoneId.systemDefault())
        if (after == null) {
            store.remove(id)
        } else {
            store.update(after)
            // A repeating reminder rolled forward; a one-shot stays stored, unscheduled, so its
            // notification can still mark it done.
            if (after.triggerAt > now) ReminderScheduler(context).schedule(after)
        }
    }

    /**
     * Notification Done. A one-shot is completed and stays visible under Done; a repeating reminder
     * already advanced when it fired, so this firing is skipped and the series stays armed.
     */
    private fun done(context: Context, id: Long) {
        manager(context)?.cancel(notificationId(id))
        val store = ReminderStore(context)
        val reminder = store.get(id) ?: return
        val now = System.currentTimeMillis()
        val updated = ReminderActions.notificationDone(reminder, now)
        store.update(updated)
        if (!updated.done && updated.triggerAt <= now) {
            // Defensive: an old notification for a reminder that no longer had a next occurrence.
            ReminderScheduler(context).cancel(id)
        }
    }

    /**
     * Re-arms the reminder ten minutes from now. A one-shot reminder fired but stayed stored, so
     * normally it is simply moved; an old notification from before the model change has no stored
     * row, and is rebuilt from the action extras with the same id only while its notification is
     * still active. A stale action must never resurrect a cancelled reminder.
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
        if (kind != ReminderLogic.KIND_TIMER &&
            kind != ReminderLogic.KIND_ALARM &&
            kind != ReminderLogic.KIND_TASK
        ) {
            return null
        }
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

        val title = when (reminder.kind) {
            ReminderLogic.KIND_ALARM -> "Alarm"
            ReminderLogic.KIND_TASK -> "Reminder"
            else -> "Timer finished"
        }
        val label = reminder.label.trim()
        val text = when {
            label.isNotEmpty() -> label
            reminder.kind == ReminderLogic.KIND_ALARM -> "It is ${time(reminder.triggerAt)}."
            reminder.kind == ReminderLogic.KIND_TASK -> "It is time."
            else -> "Your timer is done."
        }
        val body = if (reminder.note.isNotBlank()) "$text\n${reminder.note.trim()}" else text

        val open = PendingIntent.getActivity(
            context,
            ReminderActions.activityRequestCode(reminder.id),
            openAppIntent(context),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val builder = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setCategory(Notification.CATEGORY_REMINDER)
            // The actions must clear the notification; auto-cancel on a tap would make snooze
            // look like it did nothing because the notification would already be gone.
            .setAutoCancel(false)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setWhen(reminder.triggerAt)
            .setShowWhen(true)
            .setContentIntent(open)
            .addAction(action(context, reminder, ReminderActions.Action.DONE, "Done"))
            .addAction(
                action(
                    context,
                    reminder,
                    ReminderActions.Action.SNOOZE,
                    "Snooze ${ReminderActions.SNOOZE_MINUTES} min",
                ),
            )
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(context, R.drawable.ic_notification),
                    "Open",
                    open,
                ).build(),
            )

        // Android 14+ gates full-screen intents on a special app access. Without it the
        // notification is the fallback; Action permissions links to the system grant.
        if (manager.canUseFullScreenIntent()) {
            val fullScreen = PendingIntent.getActivity(
                context,
                ReminderActions.activityRequestCode(reminder.id) xor 0x2B7E1516,
                alarmIntent(context, reminder),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            builder.setFullScreenIntent(fullScreen, true)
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
        val icon = if (action == ReminderActions.Action.DONE) {
            R.drawable.ic_reminder_done
        } else {
            R.drawable.ic_notification
        }
        return Notification.Action.Builder(Icon.createWithResource(context, icon), title, pending)
            .build()
    }

    /** Notification tap and the Open action land in the app, not on the alarm screen. */
    private fun openAppIntent(context: Context): Intent = ConversationLaunch.intent(context)

    private fun alarmIntent(context: Context, reminder: Reminder): Intent =
        Intent(context, AlarmActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(EXTRA_ID, reminder.id)
            .putExtra(EXTRA_KIND, reminder.kind)
            .putExtra(EXTRA_LABEL, reminder.label)
            .putExtra(EXTRA_NOTE, reminder.note)
            .putExtra(EXTRA_TRIGGER_AT, reminder.triggerAt)

    private fun ensureChannels(manager: NotificationManager) {
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val sound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Reminders, timers, and alarms",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "Jude reminders, timers, and alarms"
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
        const val EXTRA_NOTE = "reminder_note"
        const val EXTRA_TRIGGER_AT = "reminder_trigger_at"
        const val CHANNEL_ID = "jude_reminders"

        fun notificationId(id: Long): Int = (id xor (id ushr 32)).toInt()
    }
}
