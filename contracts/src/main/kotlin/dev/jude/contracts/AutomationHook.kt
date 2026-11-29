package dev.jude.contracts

import kotlinx.serialization.Serializable

/**
 * The one phone-side call the backend's `POST /automations/hooks` makes.
 *
 * It is deliberately not a [PhoneTools] entry: the model never sees it and it has no settings
 * switch. Only the route sends it, and the phone answers with [AutomationHookResult].
 */
object AutomationHook {
    const val TOOL = "automation_webhook"

    /** The phone accepted the request; the row's status says what the engine did with it. */
    const val ACCEPTED = "accepted"

    /** No automation with that id, or it is not a webhook automation. */
    const val UNKNOWN = "unknown"

    /** The automation exists but the user paused it. */
    const val DISABLED = "disabled"

    /** The caller's text is longer than [AutomationLimits.HOOK_TEXT_MAX]. */
    const val TEXT_TOO_LONG = "text_too_long"
}

/**
 * Body of `POST /automations/hooks`: fire one webhook automation by id. [text] is optional and is
 * handed to a prompt action as turn context.
 */
@Serializable
data class AutomationHookRequest(
    val id: Long = 0L,
    val text: String = "",
)

/** 202 body. [status] is the automation row's status after the firing, e.g. `Ran`. */
@Serializable
data class AutomationHookResponse(
    val automationId: Long = 0L,
    val status: String = "",
)
