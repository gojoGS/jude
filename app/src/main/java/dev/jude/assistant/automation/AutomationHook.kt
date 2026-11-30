package dev.jude.assistant.automation

/**
 * The webhook trigger's phone-side rules.
 *
 * The tool id and code strings are the shared contract, so the phone cannot answer with a code
 * the backend route does not recognise.
 */
object AutomationHook {
    /** The device-action call the backend's `POST /automations/hooks` route sends. */
    const val TOOL = dev.jude.contracts.AutomationHook.TOOL

    const val ACCEPTED = dev.jude.contracts.AutomationHook.ACCEPTED
    const val UNKNOWN = dev.jude.contracts.AutomationHook.UNKNOWN
    const val DISABLED = dev.jude.contracts.AutomationHook.DISABLED
    const val TEXT_TOO_LONG = dev.jude.contracts.AutomationHook.TEXT_TOO_LONG

    /**
     * Null when [automation] may fire from a hook; otherwise the code the backend turns into a
     * 404. A paused or deleted automation is rejected here, so the phone is the source of truth and
     * no cached registration can fire one the user turned off.
     */
    fun reject(automation: Automation?): String? = when {
        automation == null -> UNKNOWN
        automation.trigger !is AutomationTrigger.Webhook -> UNKNOWN
        !automation.enabled -> DISABLED
        else -> null
    }

    /**
     * The prompt one hook firing sends: the stored prompt plus the caller's text as turn context.
     * A blank payload leaves the stored prompt untouched, so a notify action can ignore it.
     */
    fun promptWithText(prompt: String, text: String): String {
        val clean = text.trim()
        return if (clean.isEmpty()) prompt else "$prompt\n\nWebhook payload:\n$clean"
    }
}

/** What the engine reports to the bridge for one hook firing. */
data class AutomationHookRun(
    val accepted: Boolean,
    val code: String,
    val status: String,
    val message: String,
)
