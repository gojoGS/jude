package dev.jude.assistant.ui.conversation

import android.content.Context
import dev.jude.assistant.capture.ScreenCaptureResult
import dev.jude.assistant.capture.ScreenCaptureStatus
import dev.jude.assistant.capture.ScreenReaderService
import dev.jude.assistant.capture.ScreenSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The screen-capture feature the conversation action needs.
 *
 * It hides the settings store and the accessibility service behind one seam so the ViewModel can
 * be tested without Android and never touches the service from the main thread.
 */
internal interface ScreenCaptureGateway {

    fun isEnabled(): Boolean

    fun isConnected(): Boolean

    fun askEveryTime(): Boolean

    suspend fun capture(): ScreenCaptureResult

    companion object {
        /** The feature is off and capture returns EMPTY, for callers that supply no gateway. */
        val Unavailable: ScreenCaptureGateway = object : ScreenCaptureGateway {
            override fun isEnabled(): Boolean = false

            override fun isConnected(): Boolean = false

            override fun askEveryTime(): Boolean = true

            override suspend fun capture(): ScreenCaptureResult =
                ScreenCaptureResult(ScreenCaptureStatus.EMPTY)
        }
    }
}

/** The production gateway: settings and the live accessibility service. */
internal class AndroidScreenCaptureGateway(private val context: Context) : ScreenCaptureGateway {

    override fun isEnabled(): Boolean = ScreenSettings.enabled(context)

    override fun isConnected(): Boolean = ScreenReaderService.connected()

    override fun askEveryTime(): Boolean = ScreenSettings.askEveryTime(context)

    override suspend fun capture(): ScreenCaptureResult =
        withContext(Dispatchers.IO) { ScreenReaderService.captureCurrent() }
}
