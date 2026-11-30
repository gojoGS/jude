package dev.jude.assistant.automation

import android.content.Context
import dev.jude.assistant.actions.ActionResult
import dev.jude.assistant.diagnostics.EventLog
import dev.jude.contracts.AutomationChangeResult
import dev.jude.contracts.AutomationCreateArgs
import dev.jude.contracts.AutomationDeleteArgs
import dev.jude.contracts.AutomationItem
import dev.jude.contracts.AutomationListArgs
import dev.jude.contracts.AutomationListResult
import dev.jude.contracts.AutomationPauseArgs
import dev.jude.contracts.AutomationUpdateArgs
import java.time.ZoneId


/**
 * The five automation tools the agent can call. All validation goes through [AutomationValidation]
 * and all persistence through [AutomationStore], so a tool call and the settings screen cannot
 * disagree about what a valid automation is.
 */
class AutomationTools(context: Context) {

    private val app = context.applicationContext
    private val store = AutomationStore(app)
    private val scheduler = AutomationScheduler(app)
    private val zone: ZoneId get() = ZoneId.systemDefault()

    fun create(args: AutomationCreateArgs): ActionResult {
        val now = System.currentTimeMillis()
        val title = AutomationValidation.title(args.title)
            ?: return fail("A title of 1 to ${AutomationValidation.MAX_TITLE} characters is required.")
        val trigger = AutomationValidation.trigger(
            kind = args.trigger,
            at = args.at,
            repeat = args.repeat,
            hour = args.hour ?: -1,
            minute = args.minute ?: -1,
            days = args.days,
            packageName = args.packageName,
            text = args.text,
            plugged = args.plugged,
            percentAtMost = args.batteryAtMost,
            ssid = args.ssid,
            connected = args.connected,
            leadMinutes = args.leadMinutes ?: AutomationValidation.DEFAULT_LEAD_MINUTES,
            latitude = args.latitude,
            longitude = args.longitude,
            radiusMeters = args.radiusMeters,
            enter = args.enter,
            label = args.label,
            now = now,
            zone = zone,
        ).getOrElse { return fail(it.message ?: "Invalid trigger.") }
        val action = AutomationValidation.action(
            kind = args.action,
            title = args.notificationTitle,
            body = args.notificationBody,
            prompt = args.prompt,
            phoneTool = args.phoneTool,
            phoneArgs = args.phoneArgs?.toString().orEmpty(),
        ).getOrElse { return fail(it.message ?: "Invalid action.") }

        val automation = Automation(
            id = store.nextId(),
            title = title,
            enabled = args.enabled,
            trigger = trigger,
            action = action,
            createdAt = now,
        )
        AutomationValidation.validate(automation, now)
            .getOrElse { return fail(it.message ?: "Invalid automation.") }

        if (!store.add(automation)) {
            return fail(
                "This phone already holds ${AutomationValidation.MAX_LIST} automations; delete one first.",
            )
        }
        applyScheduling(automation)
        EventLog.add("Automation \"$title\" created (${AutomationText.summary(automation, now, zone)})")
        return ActionResult(
            true,
            "Created \"$title\": ${AutomationText.summary(automation, now, zone)}.",
            change(automation),
        )
    }

    fun list(args: AutomationListArgs): ActionResult {
        val limit = (args.limit ?: DEFAULT_LIST_LIMIT).coerceIn(1, AutomationValidation.MAX_LIST)
        val all = store.all()
        if (all.isEmpty()) {
            return ActionResult(true, "No automations yet.", AutomationListResult(emptyList()))
        }
        val shown = all.take(limit)
        return ActionResult(
            true,
            "You have ${all.size} automation${if (all.size == 1) "" else "s"}.",
            AutomationListResult(shown.map(::item)),
        )
    }

    fun update(args: AutomationUpdateArgs): ActionResult {
        if (args.id <= 0L) return fail("An automation id is required.")
        val current = store.get(args.id)
            ?: return fail("No automation has id ${args.id}.")
        val now = System.currentTimeMillis()
        var updated = current

        args.title?.let { raw ->
            val title = AutomationValidation.title(raw)
                ?: return fail("A title of 1 to ${AutomationValidation.MAX_TITLE} characters is required.")
            updated = updated.copy(title = title)
        }
        args.enabled?.let { enabled ->
            updated = updated.copy(
                enabled = enabled,
                consecutiveFailures = if (enabled) 0 else updated.consecutiveFailures,
            )
        }
        val triggerKind = args.trigger
        if (triggerKind != null) {
            // A supplied trigger replaces the whole one: the caller must resend every field it needs.
            val trigger = AutomationValidation.trigger(
                kind = triggerKind,
                at = args.at.orEmpty(),
                repeat = args.repeat.orEmpty(),
                hour = args.hour ?: -1,
                minute = args.minute ?: -1,
                days = args.days.orEmpty(),
                packageName = args.packageName.orEmpty(),
                text = args.text.orEmpty(),
                plugged = args.plugged,
                percentAtMost = args.batteryAtMost,
                ssid = args.ssid.orEmpty(),
                connected = args.connected,
                leadMinutes = args.leadMinutes ?: AutomationValidation.DEFAULT_LEAD_MINUTES,
                latitude = args.latitude,
                longitude = args.longitude,
                radiusMeters = args.radiusMeters,
                enter = args.enter,
                label = args.label.orEmpty(),
                now = now,
                zone = zone,
            ).getOrElse { return fail(it.message ?: "Invalid trigger.") }
            updated = updated.copy(trigger = trigger, consecutiveFailures = 0)
        }
        val actionKind = args.action
        if (actionKind != null) {
            val action = AutomationValidation.action(
                kind = actionKind,
                title = args.notificationTitle.orEmpty(),
                body = args.notificationBody.orEmpty(),
                prompt = args.prompt.orEmpty(),
                phoneTool = args.phoneTool.orEmpty(),
                phoneArgs = args.phoneArgs?.toString().orEmpty(),
            ).getOrElse { return fail(it.message ?: "Invalid action.") }
            updated = updated.copy(action = action, consecutiveFailures = 0)
        }
        if (updated == current) return fail("Nothing to update.")
        AutomationValidation.validate(updated, now)
            .getOrElse { return fail(it.message ?: "Invalid automation.") }

        store.update(updated)
        applyScheduling(updated)
        EventLog.add("Automation \"${updated.title}\" updated")
        return ActionResult(
            true,
            "Updated \"${updated.title}\": ${AutomationText.summary(updated, now, zone)}.",
            change(updated),
        )
    }

    fun pause(args: AutomationPauseArgs): ActionResult {
        if (args.id <= 0L) return fail("An automation id is required.")
        val current = store.get(args.id)
            ?: return fail("No automation has id ${args.id}.")
        val enabled = !args.paused
        val updated = current.copy(
            enabled = enabled,
            consecutiveFailures = if (enabled) 0 else current.consecutiveFailures,
        )
        store.update(updated)
        applyScheduling(updated)
        val verb = if (enabled) "Resumed" else "Paused"
        EventLog.add("$verb automation \"${updated.title}\"")
        return ActionResult(true, "$verb \"${updated.title}\".", change(updated))
    }

    fun delete(args: AutomationDeleteArgs): ActionResult {
        if (args.id <= 0L) return fail("An automation id is required.")
        val current = store.get(args.id)
            ?: return fail("No automation has id ${args.id}.")
        scheduler.cancel(current.id)
        GeofenceAlerts.remove(app, current.id)
        store.remove(current.id)
        AutomationWatcher.sync(app)
        EventLog.add("Automation \"${current.title}\" deleted")
        return ActionResult(true, "Deleted \"${current.title}\".", change(current.copy(enabled = false)))
    }

    /** Arms the trigger's alarm or fence, or clears it for a paused or other automation. */
    private fun applyScheduling(automation: Automation) {
        // A row that changed away from a location trigger must not keep its old circle.
        if (automation.trigger !is AutomationTrigger.Geofence) {
            GeofenceAlerts.remove(app, automation.id)
        }
        when {
            !automation.enabled -> {
                scheduler.cancel(automation.id)
                GeofenceAlerts.remove(app, automation.id)
            }
            automation.trigger is AutomationTrigger.Time -> scheduler.schedule(automation)
            automation.trigger is AutomationTrigger.CalendarEvent ->
                AutomationEngine(app).armCalendar(automation)
            automation.trigger is AutomationTrigger.Geofence ->
                AutomationEngine(app).registerGeofence(automation)
            else -> scheduler.cancel(automation.id)
        }
        AutomationWatcher.sync(app)
    }

    private fun item(automation: Automation): AutomationItem {
        val now = System.currentTimeMillis()
        return AutomationItem(
            id = automation.id,
            title = automation.title,
            enabled = automation.enabled,
            trigger = AutomationText.trigger(automation.trigger, now, zone),
            action = AutomationText.action(automation.action),
            lastRunAt = automation.lastRunAt,
            lastStatus = AutomationText.status(automation),
        )
    }

    private fun change(automation: Automation): AutomationChangeResult {
        val current = item(automation)
        return AutomationChangeResult(
            id = current.id,
            title = current.title,
            enabled = current.enabled,
            trigger = current.trigger,
            action = current.action,
            lastRunAt = current.lastRunAt,
            lastStatus = current.lastStatus,
        )
    }

    private fun fail(message: String): ActionResult = ActionResult(false, message)

    private companion object {
        const val DEFAULT_LIST_LIMIT = 50
        const val MAX_LIST = 100
    }
}
