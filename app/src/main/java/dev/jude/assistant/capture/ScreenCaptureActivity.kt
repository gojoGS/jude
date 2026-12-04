package dev.jude.assistant.capture

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ResultReceiver
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import dev.jude.assistant.R
import dev.jude.assistant.conversation.ConversationLaunch


/**
 * Shows Android's screen-capture consent dialog. The agent's `phone_screenshot` tool starts this
 * activity and returns before a person answers; consent starts [ScreenCaptureService], which
 * captures one frame, and a [ResultReceiver] brings the saved PNG back here. Because this activity
 * is still visible when the result arrives, starting the conversation from it is not a background
 * activity launch.
 */
class ScreenCaptureActivity : AppCompatActivity() {

    private var captureStarted = false

    private val consent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode != Activity.RESULT_OK || result.data == null) {
            Toast.makeText(this, getString(R.string.screen_capture_cancelled), Toast.LENGTH_LONG).show()
            finish()
            return@registerForActivityResult
        }
        requestCapture(result.resultCode, result.data!!)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            // The service owns the capture now; a recreated activity must not ask twice.
            finish()
            return
        }
        val manager = getSystemService(MediaProjectionManager::class.java)
        val request = consentIntent(manager)
        if (request == null) {
            Toast.makeText(this, getString(R.string.screen_capture_unavailable), Toast.LENGTH_LONG).show()
            finish()
            return
        }
        try {
            consent.launch(request)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, getString(R.string.screen_capture_unavailable), Toast.LENGTH_LONG).show()
            finish()
        }
    }

    /**
     * Proof of concept: ask the system for the user-choice projection, which offers a single app.
     * A single-app projection keeps mirroring that app while Jude is full-screen. Devices without
     * the choice fall back to the whole-display consent.
     */
    private fun consentIntent(manager: MediaProjectionManager?): Intent? =
        runCatching {
            manager?.createScreenCaptureIntent(MediaProjectionConfig.createConfigForUserChoice())
        }.getOrNull() ?: runCatching { manager?.createScreenCaptureIntent() }.getOrNull()

    private fun requestCapture(resultCode: Int, data: Intent) {
        if (captureStarted) return
        captureStarted = true
        val receiver = object : ResultReceiver(Handler(Looper.getMainLooper())) {
            override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                if (isFinishing || isDestroyed) return
                val path = resultData?.getString(ScreenCaptureService.KEY_PATH)
                if (resultCode == Activity.RESULT_OK && !path.isNullOrBlank()) {
                    ConversationLaunch.start(this@ScreenCaptureActivity, stagedImages = listOf(path))
                } else {
                    val error = resultData?.getString(ScreenCaptureService.KEY_ERROR)
                        ?: "Screen capture failed. Nothing was attached."
                    Toast.makeText(this@ScreenCaptureActivity, error, Toast.LENGTH_LONG).show()
                }
                finish()
            }
        }
        try {
            ScreenCaptureService.start(this, resultCode, data, receiver)
        } catch (
            // Android may refuse the projection between consent and the start call.
            @Suppress("TooGenericExceptionCaught") e: Exception,
        ) {
            Toast.makeText(this, getString(R.string.screen_capture_failed, e.message), Toast.LENGTH_LONG).show()
            finish()
        }
    }
}
