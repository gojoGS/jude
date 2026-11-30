package dev.jude.assistant.automation

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Short human labels for an automation's trigger, action, and last run. Used by the settings row,
 * the phone-tool results, and the event log, so all three describe the same automation the same way.
 */
object AutomationText {

    fun trigger(trigger: AutomationTrigger, now: Long, zone: ZoneId): String = when (trigger) {
        is AutomationTrigger.Time -> timeTrigger(trigger, now, zone)
        is AutomationTrigger.NotificationMatch -> buildString {
            append("When ${trigger.packageName.trim()} notifies")
            val text = trigger.text.trim()
            if (text.isNotEmpty()) append(" containing \"$text\"")
        }
        is AutomationTrigger.Power -> powerTrigger(trigger)
        is AutomationTrigger.Wifi ->
            "When Wi-Fi \"${trigger.ssid.trim()}\" " +
                (if (trigger.connected) "connects" else "disconnects")
        is AutomationTrigger.CalendarEvent -> calendarTrigger(trigger)
        is AutomationTrigger.Geofence -> geofenceTrigger(trigger)
        AutomationTrigger.Manual -> "When run manually"
        AutomationTrigger.Webhook -> "When a webhook fires"
    }

    fun action(action: AutomationAction): String = when (action) {
        is AutomationAction.Notify -> action.title.trim()
            .takeIf { it.isNotEmpty() }
            ?.let { "Notify \"$it\"" }
            ?: "Post a notification"
        is AutomationAction.Prompt -> "Ask Jude: ${preview(action.prompt, 80)}"
        is AutomationAction.Phone -> "Run phone action ${action.tool}"
    }

    fun summary(automation: Automation, now: Long, zone: ZoneId): String =
        "${trigger(automation.trigger, now, zone)} → ${action(automation.action)}"

    /** The last-run line: the stored status plus the local stamp, or Never run. */
    fun lastRun(automation: Automation, now: Long, zone: ZoneId): String {
        if (automation.lastRunAt <= 0L) {
            return automation.lastStatus.trim().ifEmpty { "Never run" }
        }
        val status = automation.lastStatus.trim().ifEmpty { AutomationPolicy.STATUS_RAN }
        return "$status · ${stamp(automation.lastRunAt, now, zone)}"
    }

    /** A status line for the tool result, with the failure count when it matters. */
    fun status(automation: Automation): String = when {
        automation.lastStatus.isNotBlank() -> automation.lastStatus
        automation.consecutiveFailures > 0 -> AutomationPolicy.STATUS_FAILED
        else -> "Never run"
    }

    private fun timeTrigger(
        trigger: AutomationTrigger.Time,
        now: Long,
        zone: ZoneId,
    ): String = when (trigger.repeat) {
        AutomationRepeat.ONCE -> "Once on ${dateTime(trigger.at, zone)}"
        AutomationRepeat.DAILY -> "Every day at ${clock(trigger.hour, trigger.minute)}"
        AutomationRepeat.WEEKDAYS -> "Weekdays at ${clock(trigger.hour, trigger.minute)}"
        AutomationRepeat.WEEKLY ->
            "Every ${daysLabel(trigger.days)} at ${clock(trigger.hour, trigger.minute)}"
    }

    private fun powerTrigger(trigger: AutomationTrigger.Power): String {
        val base = if (trigger.plugged) "When charging" else "When unplugged"
        return if (trigger.percentAtMost > 0) {
            "$base with battery at or below ${trigger.percentAtMost}%"
        } else {
            base
        }
    }

    private fun calendarTrigger(trigger: AutomationTrigger.CalendarEvent): String {
        val lead = "${trigger.leadMinutes} min before"
        val text = trigger.text.trim()
        return if (text.isEmpty()) "$lead your next event" else "$lead \"$text\""
    }

    /** A named fence reads as the place; an unnamed one falls back to its 4-decimal coordinates. */
    private fun geofenceTrigger(trigger: AutomationTrigger.Geofence): String {
        val label = trigger.label.trim()
        val where = label.ifEmpty { coordinates(trigger.latitude, trigger.longitude) }
        val place = if (label.isEmpty()) where else "\"$where\""
        return if (trigger.enter) "When I arrive at $place" else "When I leave $place"
    }

    private fun coordinates(latitude: Double, longitude: Double): String =
        String.format(Locale.US, "%.4f, %.4f", latitude, longitude)

    fun daysLabel(days: List<Int>): String {
        val valid = days.filter { it in 1..7 }.distinct().sorted()
        return when {
            valid.isEmpty() -> "no day"
            valid.size == 7 -> "day"
            valid.toSet() == setOf(2, 3, 4, 5, 6) -> "weekday"
            valid.toSet() == setOf(1, 7) -> "weekend"
            else -> valid.joinToString(" and ") { DAY_SHORT[it - 1] }
        }
    }

    fun clock(hour: Int, minute: Int): String =
        String.format(Locale.US, "%02d:%02d", hour, minute)

    fun stamp(at: Long, now: Long, zone: ZoneId): String {
        val target = Instant.ofEpochMilli(at).atZone(zone)
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val date = target.toLocalDate()
        val time = target.format(TIME)
        return when {
            date == today -> time
            date == today.minusDays(1) -> "yesterday $time"
            else -> target.format(DATE_TIME)
        }
    }

    private fun dateTime(at: Long, zone: ZoneId): String =
        Instant.ofEpochMilli(at).atZone(zone).format(DATE_TIME)

    private fun preview(text: String, limit: Int): String {
        val collapsed = text.replace(Regex("\\s+"), " ").trim()
        if (collapsed.length <= limit) return collapsed
        return collapsed.take(limit).trimEnd() + "…"
    }

    private val DAY_SHORT = listOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
    private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.US)
    private val DATE_TIME = DateTimeFormatter.ofPattern("MMM d, HH:mm", Locale.US)
}
