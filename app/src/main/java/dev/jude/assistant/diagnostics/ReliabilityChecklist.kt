package dev.jude.assistant.diagnostics

/** The four background checks the reliability screen reports. */
internal enum class ReliabilityItem { BATTERY, AUTOSTART, NOTIFICATIONS, EXACT_ALARMS }

/**
 * [READY] is only returned for a state the platform API confirmed. Autostart has no readable
 * state on any OEM, so it is always [MANUAL] instead of a guessed pass.
 */
internal enum class ReliabilityState { READY, NEEDS_ACTION, MANUAL }

internal fun reliabilityState(item: ReliabilityItem, granted: Boolean): ReliabilityState = when {
    item == ReliabilityItem.AUTOSTART -> ReliabilityState.MANUAL
    granted -> ReliabilityState.READY
    else -> ReliabilityState.NEEDS_ACTION
}

internal fun reliabilityReadyCount(states: List<ReliabilityState>): Int =
    states.count { it == ReliabilityState.READY }

/**
 * Where autostart lives on the vendor skin, and what to do when the intent cannot open it.
 * Only MIUI exposes a usable activity; everything else gets steps instead of a false claim.
 */
internal data class AutostartGuide(
    val label: String,
    val component: String?,
    val steps: List<String>,
)

private const val MIUI_AUTOSTART =
    "com.miui.securitycenter/com.miui.permcenter.autostart.AutoStartManagementActivity"

internal fun autostartGuide(manufacturer: String): AutostartGuide {
    val oem = manufacturer.trim().lowercase()
    return when (oem) {
        "xiaomi", "redmi", "poco" -> AutostartGuide(
            label = "MIUI",
            component = MIUI_AUTOSTART,
            steps = listOf(
                "Open Settings → Apps → Manage apps → Jude.",
                "Turn on Autostart and allow background activity.",
                "In the recents screen, lock Jude so MIUI keeps it running.",
            ),
        )
        else -> AutostartGuide(
            label = "Android",
            component = null,
            steps = listOf(
                "Open Settings → Apps → Jude → Battery and allow unrestricted background use.",
                "If the vendor has an autostart or startup manager, allow Jude there too.",
            ),
        )
    }
}

/** A scheduled self-test. Stored until another test replaces it. */
internal data class SelfTestRecord(val reminderId: Long, val scheduledAt: Long)

internal enum class SelfTestState { NONE, WAITING, DELIVERED, MISSED }

/** The event line ReminderReceiver writes when a reminder fires; the self-test looks for its id. */
internal fun reminderFiredEvent(id: Long): String = "Reminder fired: id=$id"

/**
 * [deliveredAt] is the timestamp of the matching event-log line. A reminder several minutes late
 * is still a failure for this check: the point is to catch MIUI killing the alarm.
 */
internal fun selfTestState(
    record: SelfTestRecord?,
    deliveredAt: Long?,
    now: Long,
    graceMs: Long = 3 * 60_000L,
): SelfTestState = when {
    record == null -> SelfTestState.NONE
    deliveredAt != null -> SelfTestState.DELIVERED
    now < record.scheduledAt + graceMs -> SelfTestState.WAITING
    else -> SelfTestState.MISSED
}

internal fun selfTestText(
    state: SelfTestState,
    scheduledAt: Long?,
    deliveredAt: Long?,
    time: (Long) -> String,
): String = when (state) {
    SelfTestState.NONE -> "No self-test has run."
    SelfTestState.WAITING -> "Waiting for the reminder. Lock the phone and come back after it fires."
    SelfTestState.DELIVERED ->
        "Delivered at ${deliveredAt?.let(time) ?: "unknown"}. Background reminders work on this phone."
    SelfTestState.MISSED ->
        "Not delivered. It was due at ${scheduledAt?.let(time) ?: "unknown"}. " +
            "Check battery, autostart, and notifications."
}
