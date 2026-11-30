package dev.jude.assistant.briefing

import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.content.ContextCompat
import dagger.hilt.android.AndroidEntryPoint
import dev.jude.assistant.actions.AppLabel
import dev.jude.assistant.automation.NotificationRuleMatch
import dev.jude.assistant.automation.NotificationRules
import dev.jude.assistant.backend.BackendConfig
import dev.jude.assistant.backend.JudeBackend
import dev.jude.assistant.backend.TokenProvider
import dev.jude.assistant.conversation.TurnContextBuilder
import dev.jude.assistant.data.ConversationRepository
import dev.jude.assistant.diagnostics.EventLog
import dev.jude.assistant.platform.CapabilityState
import dev.jude.assistant.platform.JudeNotificationListener
import dev.jude.assistant.voice.SonioxTtsEngine
import dev.jude.assistant.voice.VoiceSettings
import java.time.ZoneId
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch


/**
 * Runs exactly one scheduled briefing.
 *
 * The alarm arms the schedule and starts this service; a broadcast receiver is far too short-lived
 * for a chat turn or audio. It is a `specialUse` foreground service: the work is the user's own
 * scheduled request to their own backend, and holding the process at foreground importance is also
 * the guard that makes opt-in speech safe. Nothing is opened on screen and nothing is spoken unless
 * the briefing itself says so.
 */
@AndroidEntryPoint
class BriefingService : Service() {

    @Inject
    lateinit var conversations: ConversationRepository

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val handler = Handler(Looper.getMainLooper())

    private var backend: JudeBackend? = null
    private var tts: SonioxTtsEngine? = null
    private var briefing: Briefing? = null
    private var conversationId: String = ""

    /** Set once [startForeground] has run; speech is only allowed while this holds. */
    private var foregroundSafe = false

    private var finished = false

    private val timeout = Runnable {
        val target = briefing ?: return@Runnable
        backend?.cancel(conversationId)
        fail(target, BriefingStore(this), "Timed out waiting for the backend")
    }

    private val speechTimeout = Runnable {
        tts?.stop()
        stopSelf()
    }

    override fun onCreate() {
        super.onCreate()
        BriefingNotifier.ensureChannel(this)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.getLongExtra(BriefingReceiver.EXTRA_ID, -1L) ?: -1L
        val store = BriefingStore(this)
        val target = if (id > 0L) store.get(id) else null
        if (target == null || !target.enabled || !store.enabled()) {
            // A later start must not stop a briefing that is already running in this instance.
            if (!ACTIVE.get()) stopSelfResult(startId)
            return START_NOT_STICKY
        }
        // One briefing at a time. The running instance must not be stopped by the second start;
        // its own completion calls stopSelf().
        if (!ACTIVE.compareAndSet(false, true)) {
            store.setRun(
                target.id,
                BriefingRun(
                    System.currentTimeMillis(),
                    BriefingRun.SKIPPED,
                    BriefingPolicy.SkipReason.ALREADY_RUNNING.detail,
                ),
            )
            EventLog.add("Briefing ${target.name} skipped: another briefing is running")
            return START_NOT_STICKY
        }

        briefing = target
        conversationId = BriefingPolicy.conversationId(target.id)
        startForeground(
            BriefingNotifier.PROGRESS_ID,
            BriefingNotifier.progress(this, target, conversationId),
        )
        foregroundSafe = true
        execute(target, store)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        scope.cancel()
        tts?.stop()
        tts = null
        backend = null
        foregroundSafe = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        ACTIVE.set(false)
        super.onDestroy()
    }

    // ------------------------------------------------------------- execution

    /**
     * What is on the phone right now, for the prompt summary and the interrupt bypass. A missing
     * listener is not an error: the brief simply runs without a notification summary.
     */
    private fun activeNotifications(): List<BriefingNotificationItem> {
        if (!CapabilityState.notificationAccess(this)) return emptyList()
        val active = JudeNotificationListener.activeNotifications() ?: return emptyList()
        return active.sortedByDescending { it.postTime }.map { notification ->
            val extras = notification.notification.extras
            val title = extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
            BriefingNotificationItem(
                packageName = notification.packageName,
                sender = title,
                app = AppLabel.of(this, notification.packageName),
                title = title,
                text = (
                    extras?.getCharSequence(Notification.EXTRA_BIG_TEXT)
                        ?: extras?.getCharSequence(Notification.EXTRA_TEXT)
                    )?.toString().orEmpty(),
            )
        }
    }

    private fun execute(target: Briefing, store: BriefingStore) {
        val now = System.currentTimeMillis()
        val last = store.run(target.id)
        val lastDelivered = last?.takeIf { it.outcome == BriefingRun.DELIVERED }?.at
        if (BriefingPolicy.deliveredRecently(now, lastDelivered)) {
            skip(target, store, now, BriefingPolicy.SkipReason.RECENT_DELIVERY.detail)
            return
        }

        val notifications = activeNotifications()
        val rules = NotificationRules(this).all()
        val quiet = BriefingSchedule.inQuietHours(
            BriefingSchedule.minuteOfDay(now, ZoneId.systemDefault()),
            store.quietStartMinutes(),
            store.quietEndMinutes(),
        )
        val interruptMatched = NotificationRuleMatch.interruptsAny(
            rules,
            notifications.map { it.packageName to it.sender },
        )
        if (NotificationRuleMatch.quietDeliveryBlocked(quiet, target.interrupt, interruptMatched)) {
            skip(target, store, now, "Quiet hours")
            return
        }

        val connection = BackendConfig(this).connection
        if (!connection.isConfigured) {
            fail(target, store, "Pairing is missing")
            return
        }

        // One conversation per briefing: the history reads as a series of briefs, not a mixed
        // transcript. The user's own name for it is pinned so the prompt does not rename it.
        val title = BriefingPolicy.conversationTitle(target.name, target.prompt)
        // Muted apps are filtered before the model sees the notification summary.
        val prompt = BriefingNotifications.prompt(
            target.prompt,
            BriefingNotifications.visible(notifications, rules),
        )
        scope.launch {
            val started = runCatching {
                conversations.ensureConversation(conversationId, title)
                conversations.appendUser(conversationId, prompt, null, "")
            }
            val startFailure = started.exceptionOrNull()
            if (startFailure != null) {
                fail(target, store, startFailure.message ?: "Could not open the briefing conversation")
                return@launch
            }
            EventLog.add("Briefing ${target.name} started")

            val client = JudeBackend(connection) { TurnContextBuilder.build(this@BriefingService) }
            backend = client
            handler.postDelayed(timeout, TIMEOUT_MS)
            client.chat(
                conversationId,
                prompt,
                attachment = null,
                language = null,
                listener = object : JudeBackend.Listener {
                    override fun onStart() {
                        handler.post { updateProgress("Writing your brief…") }
                    }

                    override fun onDelta(delta: String) = Unit

                    override fun onDone(text: String) {
                        handler.post { deliver(target, store, text) }
                    }

                    override fun onCancelled(text: String) {
                        handler.post { fail(target, store, "Cancelled") }
                    }

                    override fun onError(message: String) {
                        handler.post { fail(target, store, message) }
                    }
                },
            )
        }
    }

    private fun deliver(target: Briefing, store: BriefingStore, text: String) {
        if (finished) return
        finished = true
        handler.removeCallbacksAndMessages(null)

        val clean = text.trim()
        // The transcript write must finish before the service stops and cancels scope.
        scope.launch {
            if (clean.isNotEmpty()) {
                runCatching {
                    conversations.upsertAssistant(conversationId, clean, null, null)
                }.onFailure {
                    EventLog.add("Briefing reply not stored: ${it.message}")
                }
            }
            completeDelivery(target, store, clean)
        }
    }

    private fun completeDelivery(target: Briefing, store: BriefingStore, clean: String) {
        store.setRun(
            target.id,
            BriefingRun(
                System.currentTimeMillis(),
                BriefingRun.DELIVERED,
                BriefingPolicy.preview(clean, 120),
            ),
        )
        EventLog.add("Briefing ${target.name} delivered (${clean.length} chars)")
        BriefingNotifier.postDelivered(this, target, conversationId, clean)

        val quiet = BriefingSchedule.inQuietHours(
            BriefingSchedule.minuteOfDay(System.currentTimeMillis(), ZoneId.systemDefault()),
            store.quietStartMinutes(),
            store.quietEndMinutes(),
        )
        if (BriefingPolicy.speakAllowed(target.speak, clean, quiet)) {
            speak(clean)
        } else {
            stopSelf()
        }
    }

    /**
     * A failure is quiet and happens at most once per run: a low-importance notification, then no
     * retry. The next attempt is the briefing's next scheduled time.
     */
    private fun fail(target: Briefing, store: BriefingStore, reason: String) {
        if (finished) return
        finished = true
        handler.removeCallbacksAndMessages(null)
        store.setRun(
            target.id,
            BriefingRun(
                System.currentTimeMillis(),
                BriefingRun.FAILED,
                BriefingPolicy.preview(reason, 120),
            ),
        )
        EventLog.add("Briefing ${target.name} failed: $reason")
        BriefingNotifier.postFailure(this, target, conversationId)
        stopSelf()
    }

    private fun skip(target: Briefing, store: BriefingStore, at: Long, reason: String) {
        if (finished) return
        finished = true
        handler.removeCallbacksAndMessages(null)
        store.setRun(target.id, BriefingRun(at, BriefingRun.SKIPPED, reason))
        EventLog.add("Briefing ${target.name} skipped: $reason")
        stopSelf()
    }

    // ----------------------------------------------------------------- speech

    /**
     * Opt-in readback uses the same Soniox path as the conversation screen. The service is already
     * foreground here, and it stays foreground until playback ends, so the phone treats this as a
     * user-visible run rather than background audio.
     */
    private fun speak(text: String) {
        if (!foregroundSafe) return
        val language = speechLanguage()
        val provider = TokenProvider(BackendConfig(this).connection)
        provider.fetch("tts") { result ->
            handler.post {
                result.onSuccess { key ->
                    if (!foregroundSafe) return@onSuccess
                    val engine = SonioxTtsEngine().also { tts = it }
                    engine.speak(
                        BriefingPolicy.speechText(text),
                        language,
                        VoiceSettings.voiceFor(this, language),
                        VoiceSettings.speed(this),
                        key,
                        object : SonioxTtsEngine.Listener {
                            override fun onSpeakingStarted() = Unit

                            override fun onFinished() {
                                handler.post { stopSelf() }
                            }

                            override fun onError(message: String) {
                                EventLog.add("Briefing speech error: $message")
                                handler.post { stopSelf() }
                            }
                        },
                    )
                    handler.postDelayed(speechTimeout, SPEECH_TIMEOUT_MS)
                }.onFailure { error ->
                    EventLog.add("Briefing speech skipped: ${error.message}")
                    stopSelf()
                }
            }
        }
    }

    /** Same two languages the conversation screen supports for typed turns. */
    private fun speechLanguage(): String {
        val language = Locale.getDefault().language
        return if (language == "en" || language == "hu") language else "en"
    }

    private fun updateProgress(text: String) {
        val target = briefing ?: return
        if (finished || !foregroundSafe) return
        getSystemService(NotificationManager::class.java)?.notify(
            BriefingNotifier.PROGRESS_ID,
            BriefingNotifier.progress(this, target, conversationId, text),
        )
    }

    companion object {
        private const val TIMEOUT_MS = 120_000L
        private const val SPEECH_TIMEOUT_MS = 120_000L

        /** Process-wide: at most one briefing runs at a time. */
        private val ACTIVE = AtomicBoolean(false)

        /**
         * Exact alarms are allowed to start a foreground service from the background on Android
         * 12+. If the platform refuses anyway, record the failure and say so once.
         */
        fun start(context: Context, briefing: Briefing) {
            try {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, BriefingService::class.java)
                        .putExtra(BriefingReceiver.EXTRA_ID, briefing.id),
                )
            } catch (
                // The platform can refuse the background start for vendor reasons.
                @Suppress("TooGenericExceptionCaught") expected: Exception,
            ) {
                EventLog.add(
                    "Briefing service start refused: ${expected.javaClass.simpleName}: ${expected.message}",
                )
                BriefingStore(context).setRun(
                    briefing.id,
                    BriefingRun(
                        System.currentTimeMillis(),
                        BriefingRun.FAILED,
                        "Android blocked the background start",
                    ),
                )
                BriefingNotifier.postFailure(
                    context,
                    briefing,
                    BriefingPolicy.conversationId(briefing.id),
                )
            }
        }
    }
}
