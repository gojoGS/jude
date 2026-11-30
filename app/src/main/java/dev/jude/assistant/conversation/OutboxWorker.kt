package dev.jude.assistant.conversation

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.os.IBinder
import android.util.Base64
import androidx.core.content.ContextCompat
import dagger.hilt.android.EntryPointAccessors
import dev.jude.assistant.R
import dev.jude.assistant.backend.BackendConfig
import dev.jude.assistant.backend.ChatAttachment
import dev.jude.assistant.backend.JudeBackend
import dev.jude.assistant.di.DataEntryPoint
import dev.jude.assistant.diagnostics.EventLog
import dev.jude.assistant.platform.AppVisibility
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull


/**
 * Sends the offline queue.
 *
 * A pass takes a snapshot of the queue once and attempts each due entry in FIFO order, one turn at
 * a time. The first failure stops the pass: a transport failure backs off, a definitive one waits
 * for the transcript's Retry action. Passes are single-flight, so a connectivity change, an alarm,
 * a screen resume, and an app start cannot replay the queue in parallel.
 */
object OutboxWorker {

    private const val REPLY_TIMEOUT_MS = 180_000L
    private const val LOG_CHARS = 80

    /** One dispatcher for passes and alarm reads, so a pass never overlaps a scheduling read. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val running = AtomicBoolean(false)
    private val rerun = AtomicBoolean(false)

    fun attemptNow(context: Context, reason: String, onDone: (() -> Unit)? = null) {
        val appContext = context.applicationContext
        if (!running.compareAndSet(false, true)) {
            rerun.set(true)
            onDone?.invoke()
            return
        }
        scope.launch {
            var armAlarm = true
            try {
                EventLog.add("Outbox pass: $reason")
                armAlarm = pass(appContext)
            } catch (
                // One pass must never kill the scheduler; the next alarm retries.
                @Suppress("TooGenericExceptionCaught") expected: Exception,
            ) {
                EventLog.add("Outbox pass failed: ${expected.javaClass.simpleName}: ${expected.message}")
            } finally {
                if (armAlarm) {
                    OutboxScheduler(appContext).armNext()
                } else {
                    OutboxScheduler(appContext).cancel()
                }
                running.set(false)
                if (rerun.getAndSet(false)) {
                    attemptNow(appContext, "queued change", onDone)
                } else {
                    onDone?.invoke()
                }
            }
        }
    }

    /** A default network came back: every waiting entry is due again, with a fresh backoff. */
    fun onConnectivity(context: Context) {
        val appContext = context.applicationContext
        scope.launch {
            val reset = data(context).outbox().resetBackoff()
            if (reset.isEmpty()) return@launch
            EventLog.add("Outbox retry on connectivity (${reset.size} waiting)")
            attemptNow(appContext, "connectivity")
        }
    }

    // ------------------------------------------------------------------ pass

    /** Returns true when an alarm should be armed from the resulting queue (false when unpaired). */
    private suspend fun pass(context: Context): Boolean {
        val now = System.currentTimeMillis()
        val entryPoint = data(context)
        val outbox = entryPoint.outbox()
        val conversations = entryPoint.conversations()
        val pass = OutboxPass(outbox.entries(), now)
        if (pass.planned.isEmpty()) return true

        val connection = BackendConfig(context).connection
        if (!connection.isConfigured) {
            // Not a transport problem: queueing again would just repeat it. Entries stay for a
            // later resume, app start, connectivity change, or pairing change, and no alarm is
            // armed so an unpaired phone cannot loop.
            EventLog.add("Outbox waiting: not paired")
            return false
        }
        val backend = JudeBackend(connection) { TurnContextBuilder.build(context) }

        while (true) {
            val entry = pass.next() ?: return true
            val current = outbox.get(entry.id) ?: continue
            when (val outcome = send(backend, current)) {
                is SendOutcome.Delivered -> deliver(context, outbox, conversations, current, outcome)
                is SendOutcome.Failed -> {
                    val failure = outcome.failure
                    outbox.recordFailure(
                        current.id,
                        failure,
                        System.currentTimeMillis(),
                        outcome.message.take(LOG_CHARS),
                    )
                    if (failure == OutboxFailure.DEFINITIVE) {
                        conversations.setDelivery(
                            current.conversationId,
                            current.id,
                            MessageDelivery.FAILED,
                            outcome.message,
                        )?.let { conversations.push(it) }
                        EventLog.add("Outbox entry failed: ${outcome.message.take(LOG_CHARS)}")
                    } else {
                        EventLog.add("Outbox retry later: ${outcome.message.take(LOG_CHARS)}")
                    }
                    pass.stop()
                    return true
                }
            }
        }
    }

    /** Sends one entry and waits for its terminal event; suspends until the reply settles. */
    private suspend fun send(backend: JudeBackend, entry: OutboxEntry): SendOutcome {
        val attachment = entry.attachment?.let { stored ->
            val file = File(stored.path)
            if (!file.isFile || file.length() <= 0L) {
                return SendOutcome.Failed(
                    OutboxFailure.DEFINITIVE,
                    "The saved attachment is missing",
                )
            }
            val bytes = runCatching { file.readBytes() }.getOrNull()
                ?: return SendOutcome.Failed(OutboxFailure.DEFINITIVE, "Could not read the attachment")
            ChatAttachment(
                name = stored.name,
                mime = stored.mime,
                size = bytes.size.toLong(),
                base64 = Base64.encodeToString(bytes, Base64.NO_WRAP),
            )
        }

        var reportedUsage: TurnUsage? = null
        val outcome = withTimeoutOrNull(REPLY_TIMEOUT_MS) {
            suspendCancellableCoroutine { continuation ->
                val settled = AtomicBoolean(false)
                fun finish(result: SendOutcome) {
                    if (settled.compareAndSet(false, true)) continuation.resume(result) { }
                }
                continuation.invokeOnCancellation { backend.cancel(entry.conversationId) }
                try {
                    backend.chat(
                        entry.conversationId,
                        entry.text,
                        attachment,
                        entry.language,
                        object : JudeBackend.Listener {
                            override fun onStart() = Unit

                            override fun onDelta(delta: String) = Unit

                            override fun onUsage(usage: TurnUsage) {
                                reportedUsage = usage
                            }

                            override fun onDone(text: String) =
                                finish(SendOutcome.Delivered(text, reportedUsage))

                            override fun onCancelled(text: String) =
                                finish(SendOutcome.Failed(OutboxFailure.DEFINITIVE, "Cancelled"))

                            override fun onError(message: String) =
                                finish(SendOutcome.Failed(OutboxFailure.DEFINITIVE, message))

                            override fun onUnreachable(message: String) =
                                finish(SendOutcome.Failed(OutboxFailure.TRANSPORT, message))
                        },
                        requestId = entry.id,
                    )
                } catch (
                    // The send path reports transport failures to finish(); any failure is transport.
                    @Suppress("TooGenericExceptionCaught") expected: Exception,
                ) {
                    finish(SendOutcome.Failed(OutboxFailure.TRANSPORT, expected.message ?: "network error"))
                }
            }
        }
        if (outcome != null) return outcome
        backend.cancel(entry.conversationId)
        return SendOutcome.Failed(
            OutboxFailure.DEFINITIVE,
            "Timed out waiting for the reply",
        )
    }

    private suspend fun deliver(
        context: Context,
        outbox: dev.jude.assistant.data.OutboxRepository,
        conversations: dev.jude.assistant.data.ConversationRepository,
        entry: OutboxEntry,
        outcome: SendOutcome.Delivered,
    ) {
        // Cancelled while the request was in flight: the answer belongs to nobody.
        if (outbox.get(entry.id) == null) return

        val text = outcome.text.trim()
        var title: String? = null
        conversations.setDelivery(
            entry.conversationId,
            entry.id,
            null,
            null,
        )?.let { updated ->
            title = updated.title
            conversations.push(updated)
        }
        if (text.isNotEmpty()) {
            conversations.insertAssistantAfter(
                entry.conversationId,
                entry.id,
                text,
                outcome.usage,
            )?.let { updated ->
                title = updated.title
                conversations.push(updated)
            }
        }
        outbox.remove(entry.id)
        EventLog.add("Outbox delivered (${text.length} chars)")
        if (!AppVisibility.visible || AppVisibility.conversationId != entry.conversationId) {
            OutboxNotifier.postDelivered(context, entry.conversationId, title, text)
        }
    }

    private fun data(context: Context): DataEntryPoint =
        EntryPointAccessors.fromApplication(
            context.applicationContext,
            DataEntryPoint::class.java,
        )

    private sealed interface SendOutcome {
        data class Delivered(val text: String, val usage: TurnUsage?) : SendOutcome

        data class Failed(val failure: OutboxFailure, val message: String) : SendOutcome
    }
}

/** Re-arms the single outbox alarm at the earliest automatic attempt. */
private val OutboxSchedulerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

class OutboxScheduler(context: Context) {

    private val context = context.applicationContext
    private val alarmManager = context.getSystemService(AlarmManager::class.java)

    fun armNext() {
        val application = context.applicationContext
        OutboxSchedulerScope.launch {
            val next = EntryPointAccessors.fromApplication(
                application,
                DataEntryPoint::class.java,
            ).outbox().earliestAttempt()
            if (next == null) {
                cancel()
            } else {
                armAt(next.coerceAtLeast(System.currentTimeMillis() + 1_000L))
            }
        }
    }

    // Lint cannot see the runtime grant check; the exact call is guarded and the inexact call is
    // the fallback, as in ReminderScheduler and AutomationScheduler.
    @SuppressLint("MissingPermission")
    fun armAt(at: Long) {
        val manager = alarmManager ?: return
        val operation = pendingIntent()
        try {
            if (manager.canScheduleExactAlarms()) {
                manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, operation)
            } else {
                manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, operation)
            }
        } catch (_: SecurityException) {
            manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, operation)
        } catch (
            // AlarmManager throws vendor runtime exceptions besides the documented SecurityException.
            @Suppress("TooGenericExceptionCaught") expected: Exception,
        ) {
            EventLog.add("Could not arm the outbox: ${expected.message}")
        }
    }

    fun cancel() {
        alarmManager?.cancel(pendingIntent())
    }

    private fun pendingIntent(): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            Intent(context, OutboxReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    companion object {
        private const val REQUEST_CODE = 0x4BF0B001
    }
}

/** One alarm attempt; the worker is single-flight, so a duplicate alarm is harmless. */
class OutboxReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // The answer can take longer than a broadcast's process priority allows, so the alarm
        // hands the pass to a foreground service. If Android refuses that start, run it here.
        if (OutboxService.start(context)) return
        val pending = goAsync()
        val finished = AtomicBoolean(false)
        val done = {
            if (finished.compareAndSet(false, true)) pending.finish()
        }
        try {
            OutboxWorker.attemptNow(context, "alarm", done)
        } catch (
            // done() must run before any failure, including an Error, leaves the receiver.
            @Suppress("TooGenericExceptionCaught") t: Throwable,
        ) {
            done()
            throw t
        }
    }
}

/** Runs one outbox pass at foreground importance, then stops itself. */
class OutboxService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        OutboxNotifier.ensureChannel(this)
        OutboxNotifier.ensureActiveChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIFICATION_ID, OutboxNotifier.active(this))
        OutboxWorker.attemptNow(this, "background retry") { stopSelf() }
        return START_NOT_STICKY
    }

    companion object {
        private const val NOTIFICATION_ID = 0x4BF0B002

        /** False when the platform refuses a background foreground-service start. */
        fun start(context: Context): Boolean = runCatching {
            ContextCompat.startForegroundService(
                context,
                Intent(context, OutboxService::class.java),
            )
            true
        }.onFailure {
            EventLog.add("Outbox service start refused: ${it.javaClass.simpleName}: ${it.message}")
        }.getOrDefault(false)
    }
}

/** Registers the process-lifetime connectivity callback that makes reconnecting trigger a pass. */
object OutboxNetwork {
    @Volatile
    private var registered = false

    fun install(context: Context) {
        if (registered) return
        val manager = context.applicationContext.getSystemService(ConnectivityManager::class.java)
            ?: return
        runCatching {
            manager.registerDefaultNetworkCallback(
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        OutboxWorker.onConnectivity(context)
                    }
                },
            )
            registered = true
        }.onFailure {
            EventLog.add("Outbox network watch failed: ${it.message}")
        }
    }
}

/** One notification per delivered queued turn, opening the conversation it belongs to. */
object OutboxNotifier {

    const val CHANNEL_ID = "jude_outbox"

    /** Low-importance channel for the short foreground pass. */
    private const val ACTIVE_CHANNEL_ID = "jude_outbox_active"

    private const val PREVIEW_CHARS = 180

    fun ensureChannel(context: Context) {
        val manager = manager(context) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.outbox_channel),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = context.getString(R.string.outbox_channel_description)
                setShowBadge(true)
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            },
        )
    }

    fun ensureActiveChannel(context: Context) {
        val manager = manager(context) ?: return
        if (manager.getNotificationChannel(ACTIVE_CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(
                ACTIVE_CHANNEL_ID,
                context.getString(R.string.outbox_active_channel),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = context.getString(R.string.outbox_active_channel_description)
                setShowBadge(false)
            },
        )
    }

    /** The short ongoing line while a background pass runs. */
    fun active(context: Context): Notification = Notification.Builder(context, ACTIVE_CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_notification)
        .setContentTitle(context.getString(R.string.outbox_active_title))
        .setContentText(context.getString(R.string.outbox_active_text))
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setShowWhen(false)
        .build()

    fun postDelivered(context: Context, conversationId: String, conversationTitle: String?, text: String) {
        val manager = manager(context) ?: return
        ensureChannel(context)
        val title = conversationTitle?.takeIf { it.isNotBlank() }
            ?: context.getString(R.string.outbox_notification_title)
        val body = preview(text).ifBlank { context.getString(R.string.outbox_notification_title) }
        val open = PendingIntent.getActivity(
            context,
            conversationId.hashCode(),
            ConversationLaunch.intent(context, conversationId = conversationId),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(context, CHANNEL_ID)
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
            .build()
        manager.notify(conversationId.hashCode(), notification)
    }

    private fun preview(text: String): String {
        val collapsed = text.replace(Regex("\\s+"), " ").trim()
        if (collapsed.length <= PREVIEW_CHARS) return collapsed
        return collapsed.take(PREVIEW_CHARS).trimEnd() + "…"
    }

    private fun manager(context: Context): NotificationManager? =
        context.applicationContext.getSystemService(NotificationManager::class.java)
}
