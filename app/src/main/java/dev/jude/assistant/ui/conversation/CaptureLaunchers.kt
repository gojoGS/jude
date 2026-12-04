package dev.jude.assistant.ui.conversation

import android.content.Context
import dev.jude.assistant.actions.ActionResult
import dev.jude.assistant.capture.CaptureActions


/**
 * The composer's screen-capture and camera entries. Both report why they could not open instead of
 * failing silently, and both delegate the launch to [CaptureActions] so the menu and the agent tools
 * cannot drift apart.
 */
internal fun interface ScreenshotCaptureGateway {
    /** Starts the consent step; returns the failure copy when it could not open. */
    fun start(): String?

    companion object {
        /** No capture in tests and previews. */
        val Noop = ScreenshotCaptureGateway { null }
    }
}

internal fun interface PhotoCaptureGateway {
    /** Opens the camera; returns the failure copy when it could not open. */
    fun start(): String?

    companion object {
        /** No camera in tests and previews. */
        val Noop = PhotoCaptureGateway { null }
    }
}

internal class AndroidScreenshotCaptureGateway(context: Context) : ScreenshotCaptureGateway {

    private val actions = CaptureActions(context)

    override fun start(): String? = actions.screenshot().failureMessage()
}

internal class AndroidPhotoCaptureGateway(context: Context) : PhotoCaptureGateway {

    private val actions = CaptureActions(context)

    override fun start(): String? = actions.takePhoto().failureMessage()
}

/** The copy the conversation shows when the capture activity did not open; null when it started. */
private fun ActionResult.failureMessage(): String? = message.takeIf { !ok }
