package dev.jude.assistant.capture

import android.content.Context
import android.content.Intent
import dev.jude.assistant.actions.ActionLaunch
import dev.jude.assistant.actions.ActionResult
import dev.jude.contracts.CaptureResult


/**
 * Opens the camera or the screen-capture consent step.
 *
 * Both tools return before the person finishes, because the MCP call must never hold a worker
 * while a camera or a system dialog owns the screen. The capture activities stage the result in
 * the conversation composer; nothing is sent automatically.
 */
class CaptureActions(context: Context) {

    private val context = context.applicationContext

    fun takePhoto(): ActionResult = ActionLaunch.open(
        context,
        listOf(Intent(context, PhotoCaptureActivity::class.java)),
        "Opening the camera. The photo is not attached yet: take it and confirm, and Jude stages " +
            "it in the conversation composer. Nothing is sent automatically.",
        { CaptureResult(awaitingCapture = "photo") },
    )

    fun screenshot(): ActionResult = ActionLaunch.open(
        context,
        listOf(Intent(context, ScreenCaptureActivity::class.java)),
        "Requesting screen capture permission. If the user allows it, Jude captures one frame and " +
            "stages it in the conversation composer. Nothing is sent automatically.",
        { CaptureResult(awaitingConsent = "screen") },
    )
}
