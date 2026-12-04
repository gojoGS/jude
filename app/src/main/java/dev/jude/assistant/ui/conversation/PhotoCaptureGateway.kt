package dev.jude.assistant.ui.conversation

import android.content.Context
import android.content.Intent
import dev.jude.assistant.capture.PhotoCaptureActivity


/**
 * Starts the system camera from the composer. The photo is staged in the composer as an unsent
 * attachment; the tool-side path in `CaptureActions` keeps its own launcher for the agent.
 */
internal fun interface PhotoCaptureGateway {
    fun start()

    companion object {
        /** No camera in tests and previews. */
        val Noop = PhotoCaptureGateway { }
    }
}

internal class AndroidPhotoCaptureGateway(context: Context) : PhotoCaptureGateway {

    private val app = context.applicationContext

    override fun start() {
        val intent = Intent(app, PhotoCaptureActivity::class.java)
            // The explicit activity still opens over the conversation the person is looking at.
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { app.startActivity(intent) }
    }
}
