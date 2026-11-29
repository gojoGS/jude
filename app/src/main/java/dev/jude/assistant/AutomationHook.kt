package dev.jude.assistant

/**
 * The webhook trigger's phone-side rules.
 *
 * [TOOL] and the code strings mirror `dev.jude.contracts.AutomationHook`. The app does not carry
 * the serialization runtime, so `ContractLinkTest` pins the two copies instead of the compiler.
 */
object AutomationHook {
    /** The device-action call the backend's `POST /automations/hooks` route sends. */
    const val TOOL = "automation_webhook"

    const val ACCEPTED = "accepted"
    const val UNKNOWN = "unknown"
    const val DISABLED = "disabled"
    const val TEXT_TOO_LONG = "text_too_long"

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
