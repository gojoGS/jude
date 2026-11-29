package dev.jude.assistant

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import org.json.JSONObject
import java.time.ZoneId
import java.util.concurrent.Executors

/**
 * The automation engine: decides whether a delivered trigger may fire, enforces the caps, and
 * executes exactly one action. It is shared by the time receiver, the notification listener, the
 * foreground watcher, and the manual Run now row, so every path sees the same rules.
 *
 * With the backend down, notification and phone actions still run; a prompt firing records
 * [AutomationPolicy.STATUS_WAITING] and stops there instead of retrying in a loop.
 */
class AutomationEngine(context: Context) {

    private val app = context.applicationContext
    private val store = AutomationStore(app)
    private val scheduler = AutomationScheduler(app)
    private val zone: ZoneId get() = ZoneId.systemDefault()

    // --------------------------------------------------------------- triggers

    /** A time alarm fired. The next occurrence is armed first, so a crash cannot lose the series. */
    fun onTimeAlarm(
        id: Long,
        now: Long = System.currentTimeMillis(),
        onDone: (() -> Unit)? = null,
    ) {
        val automation = store.get(id)
        if (automation == null) {
            onDone?.invoke()
            return
        }
        if (!automation.enabled) {
            scheduler.cancel(id)
            onDone?.invoke()
            return
        }
        if (automation.trigger !is AutomationTrigger.Time) {
            onDone?.invoke()
            return
        }
        rearm(id, now)
        attempt(id, now, onDone)
    }

    /**
     * Restores time alarms after boot or an app update and runs one missed firing once, never in a
     * burst. Non-time automations are not armed here; the watcher covers the event triggers.
     */
    fun restore(now: Long = System.currentTimeMillis()) {
        for (automation in store.all()) {
            val time = automation.trigger as? AutomationTrigger.Time
            if (!automation.enabled || time == null) {
                scheduler.cancel(automation.id)
                continue
            }
            val missed = AutomationSchedule.missed(automation, now, zone)
            if (missed == null) {
                scheduler.schedule(automation, now)
                continue
            }
            EventLog.add("Automation \"${automation.title}\" missed a firing; running once late")
            attempt(automation.id, now)
            rearm(automation.id, now)
        }
    }

    /** One posted notification reached the listener. Jude's own posts are ignored. */
    fun onNotification(
        packageName: String,
        title: String,
        text: String,
        now: Long = System.currentTimeMillis(),
    ) {
        val event = AutomationNotificationEvent(
            packageName = packageName,
            title = title,
            text = text,
            fromJude = packageName == app.packageName,
        )
        if (event.fromJude) return
        for (automation in store.all()) {
            if (!automation.enabled) continue
            val trigger = automation.trigger as? AutomationTrigger.NotificationMatch ?: continue
            if (!AutomationMatch.notification(trigger, event)) continue
            attempt(automation.id, now)
        }
    }

    fun onPower(plugged: Boolean, now: Long = System.currentTimeMillis()) {
        val percent = batteryPercent()
        for (automation in store.all()) {
            if (!automation.enabled) continue
            val trigger = automation.trigger as? AutomationTrigger.Power ?: continue
            if (!AutomationMatch.power(trigger, plugged, percent)) continue
            attempt(automation.id, now)
        }
    }

    /** Called after the connectivity broadcast; the caller persists the last-seen SSID. */
    fun onWifi(
        previousSsid: String?,
        currentSsid: String?,
        now: Long = System.currentTimeMillis(),
    ) {
        if (previousSsid == null && currentSsid == null) return
        for (automation in store.all()) {
            if (!automation.enabled) continue
            val trigger = automation.trigger as? AutomationTrigger.Wifi ?: continue
            if (!AutomationMatch.wifi(trigger, previousSsid, currentSsid)) continue
            attempt(automation.id, now)
        }
    }

    /** The editor's Run now row. Manual firings obey the same cap and cooldown as any other. */
    fun runManual(id: Long): ActionResult {
        val automation = store.get(id) ?: return ActionResult(false, "No automation has id $id.")
        if (!automation.enabled) return ActionResult(false, "That automation is paused.")
        attempt(id, System.currentTimeMillis())
        val after = store.get(id)
        val status = after?.lastStatus.orEmpty().ifBlank { AutomationPolicy.STATUS_RAN }
        val message = when (status) {
            AutomationPolicy.STATUS_RAN -> "Ran \"${automation.title}\"."
            AutomationPolicy.STATUS_RUNNING -> "Asked Jude for \"${automation.title}\"."
            else -> "\"${automation.title}\" did not run: $status."
        }
        return ActionResult(true, message)
    }

    // -------------------------------------------------------------- outcomes

    /** The prompt service reports success; the failure streak resets. */
    fun promptSucceeded(id: Long, now: Long = System.currentTimeMillis()) {
        store.setOutcome(id, AutomationPolicy.STATUS_RAN, at = now, failures = 0)
        finishOneShot(id)
    }

    /** The prompt service reports a failure, or the service could not be started at all. */
    fun promptFailed(id: Long, reason: String, now: Long = System.currentTimeMillis()) {
        val current = store.get(id) ?: return
        val failed = AutomationPolicy.promptFailed(current, now)
        store.setOutcome(
            id,
            failed.lastStatus,
            at = now,
            failures = failed.consecutiveFailures,
            enabled = failed.enabled,
        )
        EventLog.add(
            "Automation \"${current.title}\" prompt failed (${failed.consecutiveFailures}/" +
                "${AutomationPolicy.MAX_CONSECUTIVE_FAILURES}): $reason",
        )
        if (!failed.enabled) {
            EventLog.add("Automation \"${current.title}\" paused after repeated prompt failures")
        }
        finishOneShot(id)
    }

    // ---------------------------------------------------------------- firing

    private fun attempt(id: Long, now: Long, onDone: (() -> Unit)? = null) {
        val automation = store.get(id)
        if (automation == null || !automation.enabled) {
            onDone?.invoke()
            return
        }

        val block = AutomationPolicy.block(automation, now, store.runsToday(id, now, zone))
        if (block != null) {
            when (block) {
                AutomationPolicy.Block.FAILURE_PAUSE ->
                    store.setOutcome(id, AutomationPolicy.STATUS_PAUSED, enabled = false)
                AutomationPolicy.Block.DAILY_CAP,
                AutomationPolicy.Block.COOLDOWN,
                -> store.setOutcome(id, AutomationPolicy.statusFor(block))
            }
            if (block != AutomationPolicy.Block.COOLDOWN) {
                EventLog.add(
                    "Automation \"${automation.title}\" skipped: ${AutomationPolicy.statusFor(block)}",
                )
            }
            onDone?.invoke()
            return
        }

        store.recordRun(id, now, zone)
        // Start the cooldown now: a prompt turn takes time, and a second trigger while it runs must
        // not start a parallel one.
        store.setOutcome(id, automation.lastStatus, at = now)

        when (val action = automation.action) {
            is AutomationAction.Notify -> {
                AutomationNotifier.post(app, automation, action.title, action.body)
                store.setOutcome(id, AutomationPolicy.STATUS_RAN, at = now)
                EventLog.add("Automation \"${automation.title}\" ran: notification")
            }
            is AutomationAction.Phone -> {
                // A phone action can touch the network (Spotify) or the contacts provider. The
                // engine is called from the notification listener and receivers on the main
                // thread, so the execution moves to one shared worker.
                WORKER.execute {
                    try {
                        executePhone(automation, action, now)
                    } finally {
                        onDone?.invoke()
                    }
                }
            }
            is AutomationAction.Prompt -> runPrompt(automation, now)
        }

        // A prompt's turn finishes later and disables a one-shot from its outcome, so the service
        // still sees the automation as enabled when it starts.
        if (automation.action !is AutomationAction.Prompt) finishOneShot(id)
        if (automation.action !is AutomationAction.Phone) onDone?.invoke()
    }

    /** Runs one phone action off the caller's thread and records the outcome. */
    private fun executePhone(
        automation: Automation,
        action: AutomationAction.Phone,
        now: Long,
    ) {
        val args = parseArgs(action.argsJson)
        val result = if (args == null) {
            ActionResult(false, "Stored phone action arguments are not valid JSON.")
        } else {
            DeviceActions(app).execute(action.tool, args)
        }
        store.setOutcome(
            automation.id,
            if (result.ok) AutomationPolicy.STATUS_RAN else AutomationPolicy.STATUS_FAILED,
            at = now,
        )
        EventLog.addAction(
            app,
            action.tool,
            result.ok,
            "Automation \"${automation.title}\": ${result.message}",
        )
    }

    private fun runPrompt(automation: Automation, now: Long) {
        if (!BackendConfig(app).isConfigured) {
            store.setOutcome(automation.id, AutomationPolicy.STATUS_WAITING, at = now)
            EventLog.add("Automation \"${automation.title}\" waiting for the backend")
            // No second trigger is coming for a one-shot, so record it and stop rather than leave
            // an enabled row that can never run.
            finishOneShot(automation.id)
            return
        }
        store.setOutcome(automation.id, AutomationPolicy.STATUS_RUNNING, at = now)
        if (!AutomationService.startPrompt(app, automation.id)) {
            promptFailed(automation.id, "Android blocked the background start", now)
        }
    }

    /** A one-shot that passed the caps never fires again; a prompt's own result still updates the row. */
    private fun finishOneShot(id: Long) {
        val current = store.get(id) ?: return
        val time = current.trigger as? AutomationTrigger.Time ?: return
        if (time.repeat != AutomationRepeat.ONCE || !current.enabled) return
        store.setOutcome(id, current.lastStatus, enabled = false)
    }

    private fun rearm(id: Long, now: Long) {
        val current = store.get(id) ?: return
        if (!current.enabled || current.trigger !is AutomationTrigger.Time) {
            scheduler.cancel(id)
            return
        }
        val next = AutomationSchedule.nextFire(current.trigger, now + 1_000L, zone)
        if (next == null) scheduler.cancel(id) else scheduler.scheduleAt(current, next)
    }

    private fun parseArgs(raw: String): JSONObject? {
        if (raw.isBlank()) return JSONObject()
        return runCatching { JSONObject(raw) }.getOrNull()
    }

    /** The sticky battery broadcast; null when the platform reports no level. */
    private fun batteryPercent(): Int? {
        val battery = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
        val level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        if (level < 0 || scale <= 0) return null
        return (level * 100f / scale).toInt()
    }

    private companion object {
        /** One action at a time, off the main thread; same idea as the device-action worker. */
        val WORKER = Executors.newSingleThreadExecutor()
    }
}
