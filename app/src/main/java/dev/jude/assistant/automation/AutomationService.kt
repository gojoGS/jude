package dev.jude.assistant.automation

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.content.ContextCompat
import dagger.hilt.android.AndroidEntryPoint
import dev.jude.assistant.R
import dev.jude.assistant.backend.BackendConfig
import dev.jude.assistant.backend.JudeBackend
import dev.jude.assistant.conversation.ConversationLaunch
import dev.jude.assistant.conversation.TurnContextBuilder
import dev.jude.assistant.data.ConversationRepository
import dev.jude.assistant.diagnostics.EventLog
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * The foreground-safe half of the automation engine.
 *
 * Two jobs share one process and one ongoing notification: it registers the runtime charging and
 * connectivity receivers while a power/Wi-Fi automation is enabled ([ACTION_WATCH]), and it runs a
 * prompt automation's single chat turn ([ACTION_RUN]) with the same path a briefing uses. Notification
 * and phone actions are cheap and run inline in the engine, so they never need this service.
 */
@AndroidEntryPoint
class AutomationService : Service() {

    @Inject
    lateinit var conversations: ConversationRepository

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val handler = Handler(Looper.getMainLooper())

    private var backend: JudeBackend? = null
    private var automation: Automation? = null
    private var conversationId: String = ""

    private var watching = false
    private var runningPrompt = false
    private var finished = false

    private val engine: AutomationEngine by lazy { AutomationEngine(this) }

    private val timeout = Runnable {
        fail("Timed out waiting for the backend")
    }

    private val powerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val plugged = intent?.action == Intent.ACTION_POWER_CONNECTED
            engine.onPower(plugged)
        }
    }

    private val wifiReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            syncSsid()
        }
    }

    override fun onCreate() {
        super.onCreate()
        AutomationNotifier.ensureChannel(this)
        ensureActiveChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                unregisterWatchers()
                if (!runningPrompt) stopSelf()
                return START_NOT_STICKY
            }
            ACTION_RUN -> {
                startForeground(NOTIFICATION_ID, ongoing(getString(R.string.automations_running)))
                runPrompt(
                    intent.getLongExtra(EXTRA_ID, -1L),
                    intent.getStringExtra(EXTRA_PROMPT),
                )
                return START_NOT_STICKY
            }
            else -> {
                if (!AutomationWatcher.needed(this) && !runningPrompt) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return START_NOT_STICKY
                }
                startForeground(NOTIFICATION_ID, ongoing(getString(R.string.automations_watching)))
                setWatching(AutomationWatcher.needed(this))
                return START_STICKY
            }
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        scope.cancel()
        unregisterWatchers()
        // Pausing the last watcher (or Android stopping the service) can cut a turn short; record it
        // instead of leaving the row at Running forever.
        val target = automation
        if (runningPrompt && target != null) {
            finished = true
            runningPrompt = false
            engine.promptFailed(target.id, "Service stopped before the reply")
            AutomationNotifier.postFailure(this, target)
        }
        backend?.cancel(conversationId)
        backend = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        ACTIVE.set(false)
        super.onDestroy()
    }

    // ------------------------------------------------------------- watchers

    private fun setWatching(needed: Boolean) {
        if (needed) {
            if (watching) return
            val power = IntentFilter().apply {
                addAction(Intent.ACTION_POWER_CONNECTED)
                addAction(Intent.ACTION_POWER_DISCONNECTED)
            }
            val wifi = IntentFilter(ConnectivityManager.CONNECTIVITY_ACTION)
            try {
                ContextCompat.registerReceiver(
                    this,
                    powerReceiver,
                    power,
                    ContextCompat.RECEIVER_NOT_EXPORTED,
                )
                ContextCompat.registerReceiver(
                    this,
                    wifiReceiver,
                    wifi,
                    ContextCompat.RECEIVER_NOT_EXPORTED,
                )
                watching = true
                // Record the current network without firing: only a later change is a trigger.
                if (AutomationStore(this).lastSsid() == null) {
                    AutomationStore(this).setLastSsid(currentSsid())
                }
            } catch (expected: Exception) {
                EventLog.add("Automation watcher register failed: ${expected.message}")
            }
        } else {
            unregisterWatchers()
        }
    }

    private fun unregisterWatchers() {
        if (!watching) return
        watching = false
        runCatching { unregisterReceiver(powerReceiver) }
        runCatching { unregisterReceiver(wifiReceiver) }
    }

    /** Compares the live SSID with the last one; a change fires connect and disconnect matches. */
    private fun syncSsid() {
        val store = AutomationStore(this)
        val previous = store.lastSsid()
        val current = currentSsid()
        if (previous == current) return
        if (previous != null || current != null) {
            engine.onWifi(previous, current)
        }
        store.setLastSsid(current)
    }

    /** Best effort: Android hides the SSID without location access, so this returns null then. */
    private fun currentSsid(): String? {
        val manager = applicationContext.getSystemService(WifiManager::class.java) ?: return null
        return try {
            @Suppress("DEPRECATION")
            val raw = manager.connectionInfo?.ssid
            val name = raw?.trim('"')?.trim()
            when {
                name.isNullOrEmpty() -> null
                name == "<unknown ssid>" -> null
                else -> name
            }
        } catch (_: SecurityException) {
            null
        } catch (_: Exception) {
            null
        }
    }

    // ---------------------------------------------------------------- prompt

    /** [promptOverride] carries one hook's text; the stored prompt stays reusable. */
    private fun runPrompt(id: Long, promptOverride: String? = null) {
        if (id <= 0L) {
            finishPrompt()
            return
        }
        if (runningPrompt) {
            AutomationStore(this).setOutcome(id, AutomationPolicy.STATUS_SKIPPED_BUSY)
            return
        }
        val store = AutomationStore(this)
        val target = store.get(id)
        if (target == null ||
            !target.enabled ||
            target.action !is AutomationAction.Prompt
        ) {
            finishPrompt()
            return
        }
        if (!ACTIVE.compareAndSet(false, true)) {
            store.setOutcome(id, AutomationPolicy.STATUS_SKIPPED_BUSY)
            EventLog.add("Automation \"${target.title}\" skipped: another turn is running")
            finishPrompt()
            return
        }

        val connection = BackendConfig(this).connection
        if (!connection.isConfigured) {
            store.setOutcome(id, AutomationPolicy.STATUS_WAITING)
            finishPrompt()
            return
        }

        runningPrompt = true
        finished = false
        automation = target
        conversationId = AutomationPolicy.conversationId(target.id)
        val prompt = (target.action as? AutomationAction.Prompt)?.prompt ?: run {
            finishPrompt()
            return
        }
        val effective = promptOverride ?: prompt
        val title = AutomationPolicy.conversationTitle(target.title, prompt)
        scope.launch {
            val started = runCatching {
                conversations.ensureConversation(conversationId, title)
                conversations.appendUser(conversationId, effective, null, "")
            }
            val failure = started.exceptionOrNull()
            if (failure != null) {
                fail(failure.message ?: "Could not open the automation conversation")
                return@launch
            }
            EventLog.add("Automation \"${target.title}\" prompt started")

            val client = JudeBackend(connection) { TurnContextBuilder.build(this@AutomationService) }
            backend = client
            handler.postDelayed(timeout, TIMEOUT_MS)
            try {
                client.chat(
                    conversationId,
                    effective,
                    attachment = null,
                    language = null,
                    listener = object : JudeBackend.Listener {
                        override fun onStart() {
                            handler.post { updateOngoing(getString(R.string.automations_thinking)) }
                        }

                        override fun onDelta(delta: String) = Unit

                        override fun onDone(text: String) {
                            handler.post { deliver(text) }
                        }

                        override fun onCancelled(text: String) {
                            handler.post { fail("Cancelled") }
                        }

                        override fun onError(message: String) {
                            handler.post { fail(message) }
                        }
                    },
                )
            } catch (expected: Exception) {
                handler.post { fail(expected.message ?: expected.javaClass.simpleName) }
            }
        }
    }

    private fun deliver(text: String) {
        if (finished) return
        val target = automation ?: return
        finished = true
        // The reply is in hand: a service teardown during the transcript write must not report
        // the automation as failed.
        runningPrompt = false
        handler.removeCallbacksAndMessages(null)

        val clean = text.trim()
        // The transcript write must finish before finishPrompt stops the service and cancels scope.
        scope.launch {
            if (clean.isNotEmpty()) {
                runCatching {
                    conversations.upsertAssistant(conversationId, clean, null, null)
                }.onFailure {
                    EventLog.add("Automation reply not stored: ${it.message}")
                }
            }
            engine.promptSucceeded(target.id)
            EventLog.add("Automation \"${target.title}\" ran (${clean.length} chars)")
            AutomationNotifier.postPrompt(this@AutomationService, target, clean)
            finishPrompt()
        }
    }

    private fun fail(reason: String) {
        if (finished) return
        val target = automation ?: return
        finished = true
        handler.removeCallbacksAndMessages(null)
        engine.promptFailed(target.id, reason)
        AutomationNotifier.postFailure(this, target)
        finishPrompt()
    }

    private fun finishPrompt() {
        handler.removeCallbacksAndMessages(null)
        backend = null
        runningPrompt = false
        if (AutomationWatcher.needed(this)) {
            // The watcher may share this instance; keep it and put the ongoing line back.
            startForeground(NOTIFICATION_ID, ongoing(getString(R.string.automations_watching)))
            setWatching(true)
        } else {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        automation = null
        conversationId = ""
        ACTIVE.set(false)
    }

    private fun updateOngoing(text: String) {
        if (!runningPrompt) return
        getSystemService(NotificationManager::class.java)?.notify(
            NOTIFICATION_ID,
            ongoing(text),
        )
    }

    // ----------------------------------------------------------- notification

    private fun ongoing(text: String): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            ConversationLaunch.intent(this),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, ACTIVE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .build()
    }

    private fun ensureActiveChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(ACTIVE_CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(
                ACTIVE_CHANNEL_ID,
                getString(R.string.automations_active_channel),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.automations_active_channel_description)
                setShowBadge(false)
            },
        )
    }

    companion object {
        const val ACTION_WATCH = "dev.jude.assistant.action.WATCH_AUTOMATIONS"
        const val ACTION_RUN = "dev.jude.assistant.action.RUN_AUTOMATION"
        const val ACTION_STOP = "dev.jude.assistant.action.STOP_AUTOMATIONS"
        const val EXTRA_ID = "automation_id"
        const val EXTRA_PROMPT = "automation_prompt"

        private const val ACTIVE_CHANNEL_ID = "jude_automations_active"
        private const val NOTIFICATION_ID = 43
        private const val TIMEOUT_MS = 120_000L

        /** Process-wide: one prompt automation turn at a time. */
        private val ACTIVE = AtomicBoolean(false)

        /** Starts one prompt firing, optionally with a hook's text in place of the stored prompt. */
        fun startPrompt(context: Context, id: Long, prompt: String? = null): Boolean = try {
            val intent = Intent(context, AutomationService::class.java)
                .setAction(ACTION_RUN)
                .putExtra(EXTRA_ID, id)
            if (prompt != null) intent.putExtra(EXTRA_PROMPT, prompt)
            ContextCompat.startForegroundService(context, intent)
            true
        } catch (expected: Exception) {
            EventLog.add(
                "Automation service start refused: ${expected.javaClass.simpleName}: ${expected.message}",
            )
            false
        }
    }
}
