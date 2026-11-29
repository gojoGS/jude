package dev.jude.assistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Bundle

/**
 * Notifications an automation posts: the configured title/body, a prompt turn's reply, and a quiet
 * failure line. Every post carries [EXTRA_AUTOMATION_ID] so the listener can tell Jude's own
 * notifications apart; a notification trigger never matches anything this app posts.
 */
object AutomationNotifier {

    const val CHANNEL_ID = "jude_automations"
    const val EXTRA_AUTOMATION_ID = "dev.jude.assistant.extra.AUTOMATION_ID"

    private const val RECENT_CHARS = 180

    fun ensureChannel(context: Context) {
        val manager = manager(context) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.automations_channel),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = context.getString(R.string.automations_channel_description)
                setShowBadge(true)
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            },
        )
    }

    fun post(context: Context, automation: Automation, title: String, body: String) {
        post(context, automation, title, body, talk = false)
    }

    fun postPrompt(context: Context, automation: Automation, text: String) {
        val preview = preview(text).ifBlank { context.getString(R.string.automations_finished) }
        post(
            context,
            automation,
            automation.title,
            preview,
            talk = true,
            conversationId = AutomationPolicy.conversationId(automation.id),
        )
    }

    /** One quiet line per failed prompt run; the row's last-status line keeps the reason. */
    fun postFailure(context: Context, automation: Automation) {
        post(
            context,
            automation,
            automation.title,
            context.getString(R.string.automations_unreachable),
            talk = false,
        )
    }

    private fun post(
        context: Context,
        automation: Automation,
        title: String,
        body: String,
        talk: Boolean,
        conversationId: String? = null,
    ) {
        val manager = manager(context) ?: return
        ensureChannel(context)
        val open = PendingIntent.getActivity(
            context,
            AutomationPolicy.activityRequestCode(automation.id),
            openIntent(context, conversationId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val extras = Bundle().apply {
            putLong(EXTRA_AUTOMATION_ID, automation.id)
        }
        val builder = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setWhen(System.currentTimeMillis())
            .setShowWhen(true)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addExtras(extras)
        if (talk) {
            builder.addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(context, R.drawable.ic_mic),
                    context.getString(R.string.automations_talk),
                    open,
                ).build(),
            )
        }
        manager.notify(AutomationPolicy.notificationId(automation.id), builder.build())
    }

    private fun openIntent(context: Context, conversationId: String?): Intent {
        val intent = Intent(context, ConversationActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (conversationId != null) {
            intent.putExtra(ConversationActivity.EXTRA_CONVERSATION_ID, conversationId)
        }
        return intent
    }

    private fun preview(text: String): String {
        val collapsed = text.replace(Regex("\\s+"), " ").trim()
        if (collapsed.length <= RECENT_CHARS) return collapsed
        return collapsed.take(RECENT_CHARS).trimEnd() + "…"
    }

    private fun manager(context: Context): NotificationManager? =
        context.applicationContext.getSystemService(NotificationManager::class.java)
}
