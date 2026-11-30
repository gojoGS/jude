package dev.jude.assistant.automation

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import dev.jude.assistant.actions.ActionResult
import dev.jude.assistant.actions.AppLabel
import dev.jude.assistant.backend.BackendConfig
import dev.jude.assistant.briefing.BriefingSchedule
import dev.jude.assistant.briefing.BriefingStore
import dev.jude.assistant.calendar.CalendarReader
import dev.jude.assistant.devices.DeviceActions
import dev.jude.assistant.diagnostics.EventLog
import dev.jude.assistant.platform.CapabilityState
import dev.jude.contracts.JudeJson
import java.time.ZoneId
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject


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

    /**
     * An alarm fired. The next occurrence is armed first, so a crash cannot lose the series. Both
     * alarm shapes share one pending intent, so the trigger decides which path runs.
     */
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
        if (automation.trigger is AutomationTrigger.CalendarEvent) {
            onCalendarAlarm(id, now, onDone)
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
     * A calendar lead alarm fired. The provider is read again, because the event may have moved or
     * been canceled since it was armed; the next matching event is armed before the action runs.
     */
    fun onCalendarAlarm(
        id: Long,
        now: Long = System.currentTimeMillis(),
        onDone: (() -> Unit)? = null,
    ) {
        val automation = store.get(id)
        if (automation == null) {
            onDone?.invoke()
            return
        }
        val trigger = automation.trigger as? AutomationTrigger.CalendarEvent
        if (!automation.enabled || trigger == null) {
            scheduler.cancel(id)
            onDone?.invoke()
            return
        }
        if (!CapabilityState.calendarGranted(app)) {
            scheduler.cancel(id)
            markCalendarOff(automation)
            onDone?.invoke()
            return
        }
        CALENDAR_WORKER.execute {
            var handedOff = false
            try {
                val events = calendarEvents(now - AutomationCalendar.PAST_GRACE_MS)
                val due = AutomationCalendar.dueEvent(trigger, events, now)
                // Arm the next event first, and with no grace: the window that just fired is
                // already in the past and must not be armed again.
                armNext(automation, trigger, events, now + 1_000L, graceMs = 0L)
                if (due == null) {
                    EventLog.add(
                        "Automation \"${automation.title}\" skipped: its calendar event is gone",
                    )
                } else {
                    EventLog.add(
                        "Automation \"${automation.title}\" fired for " +
                            "\"${due.title.ifBlank { "an event" }}\"",
                    )
                    handedOff = true
                    attempt(id, now, onDone)
                }
        } catch (
            // The calendar provider throws vendor-specific runtime exceptions; the worker logs any.
            @Suppress("TooGenericExceptionCaught") expected: Exception,
        ) {
            EventLog.add(
                "Automation \"${automation.title}\" calendar check failed: ${expected.message}",
            )
        } finally {
            if (!handedOff) onDone?.invoke()
        }
        }
    }

    /**
     * Arms the next matching calendar event for [automation], or clears the alarm when none is
     * known. The provider read is blocking IPC, so it runs on [CALENDAR_WORKER]; [onDone] reports
     * when the arm attempt finished, which lets a boot receiver hold its broadcast open.
     */
    fun armCalendar(
        automation: Automation,
        from: Long = System.currentTimeMillis(),
        onDone: (() -> Unit)? = null,
    ) {
        val trigger = automation.trigger as? AutomationTrigger.CalendarEvent
        val current = store.get(automation.id) ?: automation
        if (trigger == null || !current.enabled) {
            scheduler.cancel(current.id)
            onDone?.invoke()
            return
        }
        if (!CapabilityState.calendarGranted(app)) {
            scheduler.cancel(current.id)
            markCalendarOff(current)
            onDone?.invoke()
            return
        }
        CALENDAR_WORKER.execute {
            try {
                armNext(current, trigger, calendarEvents(from), from)
            } catch (
                // The calendar provider throws vendor-specific runtime exceptions.
                @Suppress("TooGenericExceptionCaught") expected: Exception,
            ) {
                EventLog.add(
                    "Automation \"${current.title}\" could not read the calendar: ${expected.message}",
                )
            } finally {
                onDone?.invoke()
            }
        }
    }

    /**
     * A location fence transitioned. The direction decides: a fence registered for arrival ignores
     * a departure and vice versa. A missing grant strips the fence and says so on the row.
     */
    fun onGeofence(
        id: Long,
        entering: Boolean?,
        now: Long = System.currentTimeMillis(),
        onDone: (() -> Unit)? = null,
    ) {
        val automation = store.get(id)
        if (automation == null) {
            onDone?.invoke()
            return
        }
        val trigger = automation.trigger as? AutomationTrigger.Geofence
        if (!automation.enabled || trigger == null) {
            GeofenceAlerts.remove(app, id)
            onDone?.invoke()
            return
        }
        if (!CapabilityState.geofenceGranted(app)) {
            GeofenceAlerts.remove(app, id)
            markLocationOff(automation)
            onDone?.invoke()
            return
        }
        if (!AutomationMatch.geofence(trigger, entering)) {
            onDone?.invoke()
            return
        }
        attempt(id, now, onDone)
    }

    /**
     * Registers [automation]'s circle with the platform, or removes it when the row is paused, no
     * longer a location trigger, or the grant is gone. Registration is immediate, unlike the
     * calendar provider read, so [onDone] runs before this returns.
     */
    fun registerGeofence(automation: Automation, onDone: (() -> Unit)? = null) {
        val current = store.get(automation.id) ?: automation
        val trigger = current.trigger as? AutomationTrigger.Geofence
        if (trigger == null || !current.enabled) {
            GeofenceAlerts.remove(app, current.id)
            onDone?.invoke()
            return
        }
        if (!CapabilityState.geofenceGranted(app)) {
            GeofenceAlerts.remove(app, current.id)
            markLocationOff(current)
            onDone?.invoke()
            return
        }
        GeofenceAlerts.register(app, current)
        if (store.get(current.id)?.lastStatus == AutomationPolicy.STATUS_LOCATION_OFF) {
            store.setOutcome(current.id, "")
        }
        onDone?.invoke()
    }

    /**
     * Restores alarms after boot or an app update and runs one missed time firing once, never in a
     * burst. Time, calendar, and location automations are armed; power, Wi-Fi, notification, and
     * webhook ones are not, because their runtime watchers or inbound calls are separate.
     */
    fun restore(now: Long = System.currentTimeMillis(), onDone: (() -> Unit)? = null) {
        val automations = store.all()
        // The sentinel keeps onDone from firing before the synchronous pass has walked the list.
        val pending = AtomicInteger(1)
        val finish = {
            if (pending.decrementAndGet() == 0) onDone?.invoke()
        }
        for (automation in automations) {
            when {
                !automation.enabled -> {
                    scheduler.cancel(automation.id)
                    GeofenceAlerts.remove(app, automation.id)
                }
                automation.trigger is AutomationTrigger.Time -> {
                    val missed = AutomationSchedule.missed(automation, now, zone)
                    if (missed == null) {
                        scheduler.schedule(automation, now)
                    } else {
                        EventLog.add(
                            "Automation \"${automation.title}\" missed a firing; running once late",
                        )
                        attempt(automation.id, now)
                        rearm(automation.id, now)
                    }
                }
                automation.trigger is AutomationTrigger.CalendarEvent -> {
                    pending.incrementAndGet()
                    armCalendar(automation, now, finish)
                }
                automation.trigger is AutomationTrigger.Geofence -> {
                    // The system dropped every proximity alert at boot or update; put this one back.
                    registerGeofence(automation)
                }
                // A webhook has no alarm and no runtime receiver: the backend calls it directly.
                automation.trigger is AutomationTrigger.Webhook -> Unit
                else -> scheduler.cancel(automation.id)
            }
        }
        finish()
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
        val ruleMode = NotificationRules(app).mode(packageName, title)
        // A muted package or sender never fires anything, even an automation that would prompt.
        if (ruleMode == NotificationRuleMode.MUTE) {
            EventLog.add("Notification from ${AppLabel.of(app, packageName)} ignored by a rule")
            return
        }
        val briefingStore = BriefingStore(app)
        val quiet = BriefingSchedule.inQuietHours(
            BriefingSchedule.minuteOfDay(now, zone),
            briefingStore.quietStartMinutes(),
            briefingStore.quietEndMinutes(),
        )
        val interrupt = ruleMode == NotificationRuleMode.INTERRUPT
        for (automation in store.all()) {
            val trigger = automation.trigger as? AutomationTrigger.NotificationMatch
            val matches = automation.enabled && trigger != null &&
                AutomationMatch.notification(trigger, event)
            if (!matches) continue
            if (quiet && !interrupt && automation.action.interrupts()) {
                store.setOutcome(automation.id, AutomationPolicy.STATUS_SKIPPED_QUIET, at = now)
                EventLog.add(
                    "Automation \"${automation.title}\" skipped: quiet hours",
                )
            } else {
                attempt(automation.id, now)
            }
        }
    }

    /**
     * A notification-led action can make noise or touch the phone. Quiet hours hold those two
     * kinds back unless the matched rule says interrupt; prompt automations only write a thread.
     */
    private fun AutomationAction.interrupts(): Boolean =
        this is AutomationAction.Notify || this is AutomationAction.Phone

    fun onPower(plugged: Boolean, now: Long = System.currentTimeMillis()) {
        val percent = batteryPercent()
        for (automation in store.all()) {
            val trigger = automation.trigger as? AutomationTrigger.Power
            val matches = automation.enabled && trigger != null &&
                AutomationMatch.power(trigger, plugged, percent)
            if (matches) attempt(automation.id, now)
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
            val trigger = automation.trigger as? AutomationTrigger.Wifi
            val matches = automation.enabled && trigger != null &&
                AutomationMatch.wifi(trigger, previousSsid, currentSsid)
            if (matches) attempt(automation.id, now)
        }
    }

    /**
     * One inbound webhook firing. Rejection is decided before [attempt], so a paused automation
     * never runs and the caller learns why; everything else goes through the shared attempt path,
     * which applies the daily cap, cooldown, and failure pause unchanged.
     */
    fun runWebhook(id: Long, text: String): AutomationHookRun {
        val automation = store.get(id)
        val rejection = AutomationHook.reject(automation)
        if (rejection != null || automation == null) {
            val message = if (rejection == AutomationHook.DISABLED) {
                "Webhook automation $id is paused."
            } else {
                "No webhook automation has id $id."
            }
            return AutomationHookRun(false, rejection ?: AutomationHook.UNKNOWN, "", message)
        }
        val payload = AutomationValidation.hookText(text).getOrElse { error ->
            return AutomationHookRun(
                false,
                AutomationHook.TEXT_TOO_LONG,
                "",
                error.message ?: "Invalid webhook text.",
            )
        }
        attempt(id, System.currentTimeMillis(), hookText = payload)
        val after = store.get(id)
        val status = when {
            after == null -> AutomationPolicy.STATUS_RAN
            after.lastStatus in SKIP_STATUSES -> after.lastStatus
            // A phone action finishes on the engine's worker after attempt returns.
            automation.action is AutomationAction.Phone -> AutomationPolicy.STATUS_RUNNING
            else -> after.lastStatus.ifBlank { AutomationPolicy.STATUS_RAN }
        }
        EventLog.add("Automation \"${automation.title}\" fired by a webhook")
        val message = if (status in SKIP_STATUSES) {
            "Automation \"${automation.title}\" did not run: $status."
        } else {
            "Automation \"${automation.title}\": $status."
        }
        return AutomationHookRun(true, AutomationHook.ACCEPTED, status, message)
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

    private fun attempt(
        id: Long,
        now: Long,
        onDone: (() -> Unit)? = null,
        hookText: String? = null,
    ) {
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
            is AutomationAction.Prompt -> runPrompt(automation, now, hookText)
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

    private fun runPrompt(automation: Automation, now: Long, hookText: String? = null) {
        if (!BackendConfig(app).isConfigured) {
            store.setOutcome(automation.id, AutomationPolicy.STATUS_WAITING, at = now)
            EventLog.add("Automation \"${automation.title}\" waiting for the backend")
            // No second trigger is coming for a one-shot, so record it and stop rather than leave
            // an enabled row that can never run.
            finishOneShot(automation.id)
            return
        }
        store.setOutcome(automation.id, AutomationPolicy.STATUS_RUNNING, at = now)
        val prompt = hookText?.let {
            AutomationHook.promptWithText((automation.action as AutomationAction.Prompt).prompt, it)
        }
        if (!AutomationService.startPrompt(app, automation.id, prompt)) {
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

    /** The next matching window for [trigger], or no armed alarm. Clears a stale access status. */
    private fun armNext(
        automation: Automation,
        trigger: AutomationTrigger.CalendarEvent,
        events: List<CalendarAutomationEvent>,
        from: Long,
        graceMs: Long = AutomationCalendar.PAST_GRACE_MS,
    ) {
        val next = AutomationCalendar.nextFire(trigger, events, from, graceMs)
        if (next == null) {
            scheduler.cancel(automation.id)
        } else {
            scheduler.scheduleAt(automation, next)
        }
        if (store.get(automation.id)?.lastStatus == AutomationPolicy.STATUS_CALENDAR_OFF) {
            store.setOutcome(automation.id, "")
        }
    }

    private fun calendarEvents(from: Long): List<CalendarAutomationEvent> =
        CalendarReader.automationEvents(app, from, from + AutomationCalendar.WINDOW_MS)

    private fun markCalendarOff(automation: Automation) {
        if (store.get(automation.id)?.lastStatus == AutomationPolicy.STATUS_CALENDAR_OFF) return
        store.setOutcome(automation.id, AutomationPolicy.STATUS_CALENDAR_OFF)
        EventLog.add("Automation \"${automation.title}\" is waiting for calendar access")
    }

    private fun markLocationOff(automation: Automation) {
        if (store.get(automation.id)?.lastStatus == AutomationPolicy.STATUS_LOCATION_OFF) return
        store.setOutcome(automation.id, AutomationPolicy.STATUS_LOCATION_OFF)
        EventLog.add("Automation \"${automation.title}\" is waiting for location access")
    }

    private fun parseArgs(raw: String): JsonObject? {
        if (raw.isBlank()) return JsonObject(emptyMap())
        return runCatching { JudeJson.parseToJsonElement(raw).jsonObject }.getOrNull()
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
        /** Statuses that mean the request was accepted but the engine did not act. */
        val SKIP_STATUSES = setOf(
            AutomationPolicy.STATUS_SKIPPED_CAP,
            AutomationPolicy.STATUS_SKIPPED_COOLDOWN,
            AutomationPolicy.STATUS_SKIPPED_BUSY,
            AutomationPolicy.STATUS_PAUSED,
        )

        /** One action at a time, off the main thread; same idea as the device-action worker. */
        val WORKER = Executors.newSingleThreadExecutor()

        /** Calendar provider reads are blocking IPC and stay off the main and action threads. */
        val CALENDAR_WORKER = Executors.newSingleThreadExecutor()
    }
}
