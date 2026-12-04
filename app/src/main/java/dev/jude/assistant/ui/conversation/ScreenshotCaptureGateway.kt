package dev.jude.assistant.ui.conversation

import android.content.Context
import android.content.Intent
import dev.jude.assistant.capture.ScreenCaptureActivity


/**
 * Proof of concept: starts the one-frame MediaProjection capture instead of the accessibility
 * read. The system consent sheet offers a single app, so the frame can be the app behind
 * full-screen Jude. The capture stages the PNG in the composer; nothing is sent automatically.
 */
internal fun interface ScreenshotCaptureGateway {
    fun start()

    companion object {
        /** No capture in tests and previews. */
        val Noop = ScreenshotCaptureGateway { }
    }
}

internal class AndroidScreenshotCaptureGateway(context: Context) : ScreenshotCaptureGateway {

    private val app = context.applicationContext

    override fun start() {
        val intent = Intent(app, ScreenCaptureActivity::class.java)
            // The gateway is application-scoped; the explicit activity still opens over the
            // conversation the person is looking at.
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { app.startActivity(intent) }
    }
}
