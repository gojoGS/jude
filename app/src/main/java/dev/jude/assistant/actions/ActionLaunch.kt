package dev.jude.assistant.actions

import android.content.Context
import android.content.Intent
import dev.jude.assistant.platform.AppVisibility
import dev.jude.contracts.ToolResult


/**
 * Starts the activity an action needs, or returns the one failure the user can act on.
 *
 * Android blocks background activity launches, so the caller must have a visible Jude screen;
 * otherwise the action reports why it could not open anything.
 */
object ActionLaunch {

    private const val NOT_VISIBLE = "That needs Jude open on screen. Android blocks background app launches."
    private const val NO_HANDLER = "No app on the phone can handle that action."

    /** Tries each intent in order, skipping handlers the phone does not have. */
    fun open(
        context: Context,
        intents: List<Intent>,
        successMessage: String,
        payload: () -> ToolResult,
        onNone: () -> ActionResult = { ActionResult(false, NO_HANDLER) },
    ): ActionResult {
        if (!AppVisibility.visible) {
            return ActionResult(false, NOT_VISIBLE)
        }
        val failure = ActionFailure.startFirst(context, intents, onNone)
        if (failure != null) return failure
        return ActionResult(true, successMessage, payload())
    }
}
