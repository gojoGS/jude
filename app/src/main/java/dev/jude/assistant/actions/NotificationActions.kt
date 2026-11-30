package dev.jude.assistant.actions

import android.app.Notification
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.notification.StatusBarNotification
import dev.jude.assistant.automation.NotificationRuleMatch
import dev.jude.assistant.automation.NotificationRules
import dev.jude.assistant.platform.CapabilityState
import dev.jude.assistant.platform.JudeNotificationListener
import dev.jude.contracts.DismissNotificationArgs
import dev.jude.contracts.DismissNotificationResult
import dev.jude.contracts.ListNotificationsArgs
import dev.jude.contracts.NotificationItem
import dev.jude.contracts.NotificationsResult
import dev.jude.contracts.ReadSmsArgs
import dev.jude.contracts.ReplyNotificationArgs
import dev.jude.contracts.ReplyNotificationResult
import dev.jude.contracts.SmsConversationItem
import dev.jude.contracts.SmsMessageItem
import dev.jude.contracts.SmsResult
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale


/**
 * Reads and dismisses active notifications, and reads the texts the notification listener captured.
 * Never sends anything.
 */
class NotificationActions(context: Context) {

    private val context = context.applicationContext

    private val listenerNotConnectedMessage =
        "Notification access is enabled, but the listener is not connected yet. Open Jude once, then try again."

    fun listNotifications(args: ListNotificationsArgs): ActionResult {
        val limit = args.limit ?: 10
        if (limit !in 1..20) {
            return ActionResult(false, "Notification limit must be between 1 and 20.")
        }
        if (!CapabilityState.notificationAccess(context)) {
            return ActionResult(false, CapabilityState.NOTIFICATION_ACCESS_HINT)
        }
        if (!JudeNotificationListener.ensureConnected(context)) {
            return ActionResult(false, listenerNotConnectedMessage)
        }
        val active = JudeNotificationListener.activeNotifications()
            ?: return ActionResult(false, listenerNotConnectedMessage)
        // Muted apps and senders are omitted entirely; they never reach the model.
        val rules = NotificationRules(context).all()
        val visible = active.filterNot { notification ->
            NotificationRuleMatch.isMuted(rules, notification.packageName, notificationSender(notification))
        }
        if (visible.isEmpty()) {
            return ActionResult(
                true,
                "No notifications are active.",
                NotificationsResult(notifications = emptyList()),
            )
        }
        val sorted = visible.sortedByDescending { it.postTime }.take(limit)
        val items = sorted.map { notificationJson(it) }
        return ActionResult(
            true,
            "You have ${visible.size} active notification${if (visible.size == 1) "" else "s"}.",
            NotificationsResult(notifications = items, total = visible.size),
        )
    }

    fun dismissNotification(args: DismissNotificationArgs): ActionResult {
        val key = args.key.trim()
        if (key.isEmpty() || key.length > 500) {
            return ActionResult(false, "A notification key is required.")
        }
        if (!CapabilityState.notificationAccess(context)) {
            return ActionResult(false, CapabilityState.NOTIFICATION_ACCESS_HINT)
        }
        if (!JudeNotificationListener.ensureConnected(context)) {
            return ActionResult(false, listenerNotConnectedMessage)
        }
        val active = JudeNotificationListener.activeNotifications()
            ?: return ActionResult(false, listenerNotConnectedMessage)
        val target = active.firstOrNull { it.key == key }
            ?: return ActionResult(false, "No active notification has that key.")
        if (!target.isClearable) {
            return ActionResult(false, "That notification is ongoing, so Android will not let Jude dismiss it.")
        }
        if (!JudeNotificationListener.cancelNotification(key)) {
            return ActionResult(false, "Android did not dismiss that notification.")
        }
        val label = AppLabel.of(context, target.packageName)
        return ActionResult(
            true,
            "Dismissed the $label notification.",
            DismissNotificationResult(key = key, packageName = target.packageName, app = label),
        )
    }

    /**
     * One quick reply through the notification's own RemoteInput action, never a synthesized SMS.
     * The confirmation sheet runs before this on the bridge, and the action history records only
     * the app and the key: the reply text never enters a log.
     */
    fun replyNotification(args: ReplyNotificationArgs): ActionResult {
        val reply = when (val validation = NotificationReply.validate(args.key, args.text)) {
            is NotificationReply.Validation.Invalid -> return ActionResult(false, validation.message)
            is NotificationReply.Validation.Valid -> validation
        }
        if (!CapabilityState.notificationAccess(context)) {
            return ActionResult(false, CapabilityState.NOTIFICATION_ACCESS_HINT)
        }
        if (!JudeNotificationListener.ensureConnected(context)) {
            return ActionResult(false, listenerNotConnectedMessage)
        }
        val active = JudeNotificationListener.activeNotifications()
            ?: return ActionResult(false, listenerNotConnectedMessage)
        val target = active.firstOrNull { it.key == reply.key }
            ?: return ActionResult(false, "No active notification has that key.")
        val label = AppLabel.of(context, target.packageName)
        if (NotificationRules(context).isMuted(target.packageName, notificationSender(target))) {
            return ActionResult(false, "Notifications from $label are muted, so Jude will not reply.")
        }
        val action = target.notification.actions.orEmpty().firstOrNull { candidate ->
            candidate.actionIntent != null &&
                candidate.remoteInputs.orEmpty().any { it.allowFreeFormInput }
        } ?: return ActionResult(false, "$label does not offer a quick reply.")
        val remoteInput = action.remoteInputs.orEmpty()
            .first { it.allowFreeFormInput }
        val intent = Intent()
        val results = Bundle().apply { putCharSequence(remoteInput.resultKey, reply.text) }
        return try {
            RemoteInput.addResultsToIntent(action.remoteInputs, intent, results)
            action.actionIntent.send(context, 0, intent)
            ActionResult(
                true,
                "Sent a reply to $label.",
                ReplyNotificationResult(
                    key = reply.key,
                    packageName = target.packageName,
                    app = label,
                ),
            )
        } catch (e: Exception) {
            ActionResult(false, "Android did not send the reply to $label.")
        }
    }

    /**
     * Reads recent texts. With SMS access this is the real inbox (newest first); otherwise it falls
     * back to what the notification listener captured, so older history is invisible until access
     * is granted. OTP codes are kept: reading a one-time message is an explicit use case.
     */
    fun readSms(args: ReadSmsArgs): ActionResult {
        val contact = args.contact.trim()
        val query = args.query.trim()
        val limit = args.limit ?: 10
        smsProblem(contact, query, limit)?.let { return ActionResult(false, it) }
        val inboxAccess = SmsInboxReader.hasAccess(context)
        if (!inboxAccess && CapabilityState.notificationAccess(context)) {
            // Refresh from the notifications on screen: the fallback only knows what they carry.
            JudeNotificationListener.seedSmsNow()
        }
        val all = if (inboxAccess) SmsInboxReader.recent(context) else SmsMessageStore.all(context)
        val source = if (inboxAccess) "inbox" else "notifications"
        val conversations = SmsInbox.conversations(all).map { conversation ->
            SmsConversationItem(
                from = conversation.from,
                lastAt = conversation.lastAt,
                time = smsTime(conversation.lastAt),
                count = conversation.count,
            )
        }
        val payload = SmsResult(
            messages = emptyList(),
            conversations = conversations,
            matched = 0,
            total = 0,
            source = source,
            note = if (inboxAccess) {
                null
            } else {
                "SMS inbox access is not granted. This only includes texts captured from " +
                    "notifications while notification access was on; older inbox history is " +
                    "invisible. Grant READ_SMS with Shizuku or adb to read the inbox."
            },
        )
        if (all.isEmpty()) {
            val summary = if (inboxAccess) {
                "The SMS inbox has no readable texts."
            } else {
                "SMS inbox access is not granted, and no texts have been captured from " +
                    "notifications. Jude cannot read inbox history without SMS access."
            }
            return ActionResult(true, summary, payload)
        }
        val matched = SmsInbox.filter(all, contact, query)
        val messages = matched.take(limit).map { message ->
            SmsMessageItem(
                from = message.from,
                text = message.text,
                at = message.at,
                time = smsTime(message.at),
            )
        }
        return ActionResult(
            true,
            smsSummary(
                matchedCount = matched.size,
                shown = messages.size,
                contact = contact,
                query = query,
                inboxAccess = inboxAccess,
            ),
            payload.copy(
                messages = messages,
                matched = matched.size,
                shown = messages.size,
                total = all.size,
            ),
        )
    }

    private fun smsProblem(contact: String, query: String, limit: Int): String? {
        if (contact.length > SmsInbox.MAX_FROM_CHARS) {
            return "SMS contact filter can be at most ${SmsInbox.MAX_FROM_CHARS} characters."
        }
        if (query.length > 100) return "SMS search can be at most 100 characters."
        if (limit !in 1..30) return "SMS limit must be between 1 and 30."
        return null
    }

    private fun smsSummary(
        matchedCount: Int,
        shown: Int,
        contact: String,
        query: String,
        inboxAccess: Boolean,
    ): String {
        val label = if (inboxAccess) "inbox texts" else "captured texts"
        val filtered = contact.isNotEmpty() || query.isNotEmpty()
        val limitation =
            if (inboxAccess) "" else " SMS inbox access is not granted, so older texts are invisible."
        return when {
            matchedCount > 0 && matchedCount > shown ->
                "Showing $shown of $matchedCount " +
                    (if (filtered) "matching " else "") +
                    "${if (inboxAccess) "inbox" else "captured"} " +
                    "text${if (matchedCount == 1) "" else "s"}, newest first.$limitation"
            matchedCount > 0 ->
                "Found $matchedCount ${if (filtered) "matching " else ""}" +
                    "text${if (matchedCount == 1) "" else "s"}, newest first.$limitation"
            contact.isNotEmpty() && query.isNotEmpty() -> "No $label match that contact and keyword."
            contact.isNotEmpty() -> "No $label from ${ActionCopy.clip(contact, 60)}."
            else -> "No $label contain ${ActionCopy.clip(query, 60)}."
        }
    }


    /** A notification's title doubles as its sender for sender rules and MessagingStyle posts. */
    private fun notificationSender(notification: StatusBarNotification): String =
        notification.notification.extras
            ?.getCharSequence(Notification.EXTRA_TITLE)
            ?.toString()
            .orEmpty()

    private fun notificationJson(notification: StatusBarNotification): NotificationItem {
        val extras = notification.notification.extras
        val title = safeNotificationText(extras.getCharSequence(Notification.EXTRA_TITLE), 120)
        val body = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT)
        return NotificationItem(
            key = notification.key,
            packageName = notification.packageName,
            app = AppLabel.of(context, notification.packageName),
            title = title,
            text = safeNotificationText(body, 240),
            postedAt = notification.postTime,
            ongoing = notification.isOngoing,
            clearable = notification.isClearable,
        )
    }

    private fun safeNotificationText(value: CharSequence?, limit: Int): String {
        if (value == null) return ""
        var text = value.toString().replace(Regex("\\s+"), " ").trim()
        // Messaging and bank codes are one-time secrets; keep the notification useful but not the code.
        if (otpHint.containsMatchIn(text)) text = otpCode.replace(text, "••••")
        return if (text.length <= limit) text else text.take(limit - 1).trimEnd() + "…"
    }

    private fun smsTime(at: Long): String =
        if (at <= 0L) "" else SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(at))
}

// One-time codes are never surfaced verbatim when the notification says it is a code.
private val otpHint = Regex("(?i)\\b(otp|one[- ]time|verification|verify|code|kód|kódot|jelszó)\\b")
private val otpCode = Regex("\\b\\d{4,8}\\b")
