package dev.jude.assistant.automation

/**
 * One calendar instance as the automation trigger sees it. [canceled] is already resolved by the
 * reader from `CalendarContract.Instances.STATUS`, so selection stays Android-free and testable.
 */
data class CalendarAutomationEvent(
    val begin: Long,
    val end: Long,
    val allDay: Boolean,
    val title: String,
    val canceled: Boolean = false,
)

/**
 * Pure selection for calendar triggers: which event the next alarm is for, and whether a delivered
 * alarm still has a matching event. Times are epoch millis and every decision is a plain comparison,
 * so the window, grace, and ordering branches run as JVM tests without the provider.
 *
 * A window that is already more than [PAST_GRACE_MS] old is skipped rather than fired late; an event
 * that already began is never armed again, which is what stops the firing path from re-arming the
 * event it just announced.
 */
object AutomationCalendar {

    /** How far ahead the provider is read; the trigger only ever looks at the next event. */
    const val WINDOW_MS = 7L * 24 * 60 * 60 * 1000

    /** A lead window this far in the past is stale; arming skips to the next matching event. */
    const val PAST_GRACE_MS = 60_000L

    /** When the alarm for [event] is due: its start minus the lead. */
    fun alarmAt(trigger: AutomationTrigger.CalendarEvent, event: CalendarAutomationEvent): Long =
        event.begin - trigger.leadMinutes * 60_000L

    /**
     * The next alarm instant strictly after [now] - [graceMs], or null. Events are considered by
     * start time, so the earliest matching event wins. A matching event that already began is
     * skipped: its window has passed even if its alarm fired late.
     */
    fun nextFire(
        trigger: AutomationTrigger.CalendarEvent,
        events: List<CalendarAutomationEvent>,
        now: Long,
        graceMs: Long = PAST_GRACE_MS,
    ): Long? = events
        .asSequence()
        .filter { it.begin > now && AutomationMatch.calendar(trigger, it) }
        .sortedBy { it.begin }
        .map { alarmAt(trigger, it) }
        .firstOrNull { it > now - graceMs }

    /**
     * The matching event a delivered alarm is for, or null when it was canceled, moved, or the
     * window is long gone. [now] at or after the alarm is enough: an alarm delivered late still
     * fires while the event has not started more than [PAST_GRACE_MS] ago.
     */
    fun dueEvent(
        trigger: AutomationTrigger.CalendarEvent,
        events: List<CalendarAutomationEvent>,
        now: Long,
    ): CalendarAutomationEvent? = events
        .asSequence()
        .filter { it.begin > now - PAST_GRACE_MS && AutomationMatch.calendar(trigger, it) }
        .sortedBy { it.begin }
        .firstOrNull { alarmAt(trigger, it) <= now }
}
