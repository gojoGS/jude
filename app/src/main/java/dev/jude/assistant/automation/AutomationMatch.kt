package dev.jude.assistant.automation

/** One posted notification as the engine sees it. [fromJude] is true for Jude's own posts. */
data class AutomationNotificationEvent(
    val packageName: String,
    val title: String = "",
    val text: String = "",
    val fromJude: Boolean = false,
)

/**
 * Trigger matching. Every function is a pure predicate over the event the platform just delivered,
 * so a trigger can never fire from its own bookkeeping. Notification matching ignores anything Jude
 * posted, which is the "an automation can never trigger itself" rule: the post that an automation
 * causes must not come back as its own input.
 */
object AutomationMatch {

    fun notification(
        trigger: AutomationTrigger.NotificationMatch,
        event: AutomationNotificationEvent,
    ): Boolean {
        if (event.fromJude) return false
        if (!event.packageName.equals(trigger.packageName, ignoreCase = true)) return false
        val needle = trigger.text.trim()
        if (needle.isEmpty()) return true
        return event.title.contains(needle, ignoreCase = true) ||
            event.text.contains(needle, ignoreCase = true)
    }

    /** [percent] is null when Android reports no level; a threshold then cannot match. */
    fun power(trigger: AutomationTrigger.Power, plugged: Boolean, percent: Int?): Boolean {
        if (trigger.plugged != plugged) return false
        if (trigger.percentAtMost <= 0) return true
        return percent != null && percent in 0..trigger.percentAtMost
    }

    /**
     * A connect matches the current SSID; a disconnect matches the network that was just left. SSID
     * reads are best effort: without location access Android returns no name, and then nothing
     * matches rather than guessing the network.
     */
    fun wifi(
        trigger: AutomationTrigger.Wifi,
        previousSsid: String?,
        currentSsid: String?,
    ): Boolean = if (trigger.connected) {
        currentSsid != null && currentSsid.equals(trigger.ssid, ignoreCase = true)
    } else {
        previousSsid != null &&
            previousSsid.equals(trigger.ssid, ignoreCase = true) &&
            !previousSsid.equals(currentSsid, ignoreCase = true)
    }

    /** Timed only; canceled events never match, and an empty filter matches any title. */
    fun calendar(
        trigger: AutomationTrigger.CalendarEvent,
        event: CalendarAutomationEvent,
    ): Boolean {
        if (event.allDay || event.canceled) return false
        val needle = trigger.text.trim()
        if (needle.isEmpty()) return true
        return event.title.contains(needle, ignoreCase = true)
    }

    /**
     * A geofence alert carries only the transition direction, so that is the whole test. A
     * delivered alert with no direction (a hand-built broadcast) never matches instead of guessing.
     */
    fun geofence(trigger: AutomationTrigger.Geofence, entering: Boolean?): Boolean =
        entering != null && entering == trigger.enter
}
