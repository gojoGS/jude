package dev.jude.assistant.automation

import dev.jude.contracts.AutomationLimits
import java.time.Instant
import java.time.ZoneId



/**
 * Caps, safety rules, statuses, and identity codes for automations. No Android, so the daily cap,
 * cooldown, failure pause, and one-shot arithmetic stay unit-testable.
 *
 * The engine allows one action per firing and never retries a firing: a prompt turn is one chat
 * call, a notification is one post, a phone action is one execution.
 */
object AutomationPolicy {

    /** Hard cap per automation per local day, whatever the trigger. */
    const val DAILY_CAP = AutomationLimits.DAILY_CAP

    /** A second firing inside this window is skipped, so a chatty trigger cannot burst. */
    const val COOLDOWN_MS = AutomationLimits.COOLDOWN_MS

    /** Three prompt failures in a row pause the automation; the enabled switch is the pause. */
    const val MAX_CONSECUTIVE_FAILURES = AutomationLimits.MAX_CONSECUTIVE_FAILURES

    const val STATUS_RAN = "Ran"
    const val STATUS_FAILED = "Failed"
    const val STATUS_RUNNING = "Running"
    const val STATUS_SKIPPED_CAP = "Skipped - daily cap"
    const val STATUS_SKIPPED_COOLDOWN = "Skipped - cooldown"
    const val STATUS_SKIPPED_BUSY = "Skipped - another turn is running"
    const val STATUS_SKIPPED_QUIET = "Skipped - quiet hours"
    const val STATUS_WAITING = "Waiting for backend"
    const val STATUS_PAUSED = "Paused after 3 prompt failures"

    /** Calendar triggers keep their row, but nothing is armed until the grant exists. */
    const val STATUS_CALENDAR_OFF = "Calendar access is off"

    /** Location triggers keep their row, but no fence is registered until the grants exist. */
    const val STATUS_LOCATION_OFF = "Location access is off"

    /** Why a firing is blocked before any work happens. Null means it may run. */
    enum class Block { FAILURE_PAUSE, DAILY_CAP, COOLDOWN }

    /**
     * Order matters: a paused automation cannot fire even if its trigger keeps arriving; the cap is
     * checked before the cooldown so the row says the more useful reason; a recent run is last.
     */
    fun block(automation: Automation, now: Long, runsToday: Int): Block? = when {
        automation.action is AutomationAction.Prompt &&
            automation.consecutiveFailures >= MAX_CONSECUTIVE_FAILURES ->
            Block.FAILURE_PAUSE
        runsToday >= DAILY_CAP -> Block.DAILY_CAP
        automation.lastRunAt > 0L && now - automation.lastRunAt < COOLDOWN_MS -> Block.COOLDOWN
        else -> null
    }

    fun statusFor(block: Block): String = when (block) {
        Block.FAILURE_PAUSE -> STATUS_PAUSED
        Block.DAILY_CAP -> STATUS_SKIPPED_CAP
        Block.COOLDOWN -> STATUS_SKIPPED_COOLDOWN
    }

    /** A successful prompt turn clears the failure streak. */
    fun promptSucceeded(automation: Automation, now: Long): Automation =
        automation.copy(
            lastRunAt = now,
            lastStatus = STATUS_RAN,
            consecutiveFailures = 0,
        )

    /**
     * A failed prompt turn counts once. The third failure in a row clears the enabled switch, so a
     * broken backend cannot keep a prompt automation trying all day; the user re-enables it.
     */
    fun promptFailed(automation: Automation, now: Long): Automation {
        val failures = automation.consecutiveFailures + 1
        val paused = failures >= MAX_CONSECUTIVE_FAILURES
        return automation.copy(
            lastRunAt = now,
            lastStatus = if (paused) STATUS_PAUSED else STATUS_FAILED,
            consecutiveFailures = failures,
            enabled = if (paused) false else automation.enabled,
        )
    }

    /** Local calendar day for the daily counter, e.g. `2026-11-29`. */
    fun dayKey(at: Long, zone: ZoneId): String =
        Instant.ofEpochMilli(at).atZone(zone).toLocalDate().toString()

    /** One conversation per prompt automation, so its turns stay in their own thread. */
    fun conversationId(id: Long): String = "automation-$id"

    fun conversationTitle(title: String, prompt: String = ""): String {
        val text = sequenceOf(title, prompt)
            .map { it.replace(Regex("\\s+"), " ").trim() }
            .firstOrNull { it.isNotEmpty() }
            ?: "Automation"
        return "Automation · ${text.take(52).trimEnd()}"
    }

    // ------------------------------------------------------------ identities

    /** Exact-alarm request code, distinct from reminders and briefings. */
    fun alarmRequestCode(id: Long): Int = mixedCode(id) xor 0x2A7C31F5

    /** Result notification id for one automation. */
    fun notificationId(id: Long): Int = mixedCode(id) xor 0x6B31D20A

    /** Notification tap target for a prompt automation's conversation. */
    fun activityRequestCode(id: Long): Int = mixedCode(id) xor 0x17E2A64D

    /** Proximity-alert PendingIntent, salted apart from the alarm and notification codes. */
    fun geofenceRequestCode(id: Long): Int = mixedCode(id) xor 0x5C3B71A9

    /** Same 64-to-32-bit spread as [ReminderActions], salted per use so ids never collide. */
    private fun mixedCode(id: Long): Int {
        var value = id
        value = value xor (value ushr 33)
        value *= -0xae502812aa7333L
        value = value xor (value ushr 29)
        value *= -0x3b314601e57a13adL
        value = value xor (value ushr 32)
        return value.toInt()
    }
}
