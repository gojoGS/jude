package dev.jude.assistant.platform

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import dev.jude.assistant.backend.SpotifyCallbackActivity
import dev.jude.assistant.capture.PhotoCaptureActivity
import dev.jude.assistant.capture.ScreenCaptureActivity
import dev.jude.assistant.reminders.AlarmActivity
import dev.jude.assistant.ui.navigation.JudeRouteNames

/**
 * Debug-only entry point so a script or an emulator session can open any screen without walking
 * the UI. Declared exported in the debug manifest and absent from release builds.
 *
 * Usage: `adb shell am start -n dev.jude.assistant/.platform.DebugNavActivity --es screen route:devices`
 */
class DebugNavActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val target = intent.getStringExtra(EXTRA_SCREEN)
        // "route:<name>" opens the Compose shell at that destination; the OS activities open
        // themselves because only the system can hand them their intent.
        if (target != null && target.startsWith(COMPOSE_PREFIX)) {
            startActivity(
                Intent(this, MainActivity::class.java).putExtra(
                    JudeRouteNames.EXTRA_ROUTE,
                    target.removePrefix(COMPOSE_PREFIX),
                ),
            )
            finish()
            return
        }
        val destination = SCREENS[target]
        if (destination == null) {
            finish()
            return
        }
        startActivity(Intent(this, destination))
        finish()
    }

    private companion object {
        const val EXTRA_SCREEN = "screen"

        /** Screens whose destination is a Compose route rather than an activity. */
        const val COMPOSE_PREFIX = "route:"

        /** The OS entry points that still need an activity; everything else is a route. */
        val SCREENS: Map<String, Class<out Activity>> = mapOf(
            "alarm" to AlarmActivity::class.java,
            "photo" to PhotoCaptureActivity::class.java,
            "screencapture" to ScreenCaptureActivity::class.java,
            "share" to ShareActivity::class.java,
            "spotify" to SpotifyCallbackActivity::class.java,
        )
    }
}
