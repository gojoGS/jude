package dev.jude.assistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon

/**
 * Notifications for scheduled briefings.
 *
 * A separate low-importance channel keeps a briefing quiet: it never borrows the reminder channel
 * and never rings like an alarm. Neither result opens an activity by itself; the user taps.
 */
object BriefingNotifier {

    const val CHANNEL_ID = "jude_briefings"

    /** Fixed id for the foreground "working" notification; results use per-briefing ids. */
    const val PROGRESS_ID = 0x4BF00001

    private const val FAILURE_TEXT = "Jude could not reach your laptop."

    fun ensureChannel(context: Context) {
        val manager = manager(context) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "Scheduled briefings",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Jude's scheduled briefings. Quiet: never an alarm."
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            },
        )
    }

    fun progress(
        context: Context,
        briefing: Briefing,
        conversationId: String,
        text: String = "Preparing your brief…",
    ): Notification = base(context, briefing, conversationId)
        .setContentTitle(briefing.name)
        .setContentText(text)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .build()

    fun postDelivered(
        context: Context,
        briefing: Briefing,
        conversationId: String,
        text: String,
    ) {
        val manager = manager(context) ?: return
        ensureChannel(context)
        val preview = BriefingPolicy.preview(text).ifBlank { "Your brief is ready." }
        val talk = PendingIntent.getActivity(
            context,
            BriefingPolicy.actionRequestCode(briefing.id),
            openIntent(context, conversationId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val builder = base(context, briefing, conversationId)
            .setContentTitle(briefing.name)
            .setContentText(preview)
            .setStyle(Notification.BigTextStyle().bigText(preview))
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(context, R.drawable.ic_mic),
                    "Talk",
                    talk,
                ).build(),
            )
        manager.notify(BriefingPolicy.notificationId(briefing.id), builder.build())
    }

    /**
     * One quiet line per failed run. No retry is scheduled: the next delivery is the briefing's
     * normal next occurrence, so a stopped laptop cannot produce a notification loop.
     */
    fun postFailure(context: Context, briefing: Briefing, conversationId: String) {
        val manager = manager(context) ?: return
        ensureChannel(context)
        val builder = base(context, briefing, conversationId)
            .setContentTitle(briefing.name)
            .setContentText(FAILURE_TEXT)
            .setStyle(Notification.BigTextStyle().bigText(FAILURE_TEXT))
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
        manager.notify(BriefingPolicy.notificationId(briefing.id), builder.build())
    }

    private fun base(
        context: Context,
        briefing: Briefing,
        conversationId: String,
    ): Notification.Builder = Notification.Builder(context, CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_notification)
        .setCategory(Notification.CATEGORY_MESSAGE)
        .setVisibility(Notification.VISIBILITY_PRIVATE)
        .setWhen(System.currentTimeMillis())
        .setShowWhen(true)
        .setContentIntent(
            PendingIntent.getActivity(
                context,
                BriefingPolicy.activityRequestCode(briefing.id),
                openIntent(context, conversationId),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ),
        )

    private fun openIntent(context: Context, conversationId: String): Intent =
        Intent(context, ConversationActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(ConversationActivity.EXTRA_CONVERSATION_ID, conversationId)

    private fun manager(context: Context): NotificationManager? =
        context.applicationContext.getSystemService(NotificationManager::class.java)
}
