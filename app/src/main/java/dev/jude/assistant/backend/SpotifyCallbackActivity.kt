package dev.jude.assistant.backend

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import dev.jude.assistant.R
import dev.jude.assistant.platform.JudeActivity
import dev.jude.assistant.platform.MainActivity
import dev.jude.assistant.ui.navigation.JudeRouteNames

/**
 * Receives `jude://spotify-callback` from the browser, validates the OAuth state, exchanges the
 * code on a background thread, then returns to Settings, Integrations. The tokens go straight into
 * the Keystore-backed store; this screen never displays or logs them.
 */
class SpotifyCallbackActivity : JudeActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val data = intent?.data
        if (data == null || data.scheme != "jude" || data.host != "spotify-callback") {
            finish()
            return
        }
        val error = data.getQueryParameter("error").orEmpty()
        if (error.isNotEmpty()) {
            Toast.makeText(
                this,
                getString(R.string.toast_spotify_cancelled),
                Toast.LENGTH_LONG,
            ).show()
            openSettings()
            return
        }
        val code = data.getQueryParameter("code").orEmpty()
        val state = data.getQueryParameter("state").orEmpty()
        showProgress()
        val appContext = applicationContext
        Thread {
            val failure = try {
                SpotifyAuth.completeAuth(appContext, code, state)
                null
            } catch (e: SpotifyAuthException) {
                e.message ?: getString(R.string.spotify_signin_failed)
            } catch (
                // Anything other than a Spotify auth error is still a failed sign-in for the user.
                @Suppress("TooGenericExceptionCaught") expected: Exception,
            ) {
                getString(R.string.spotify_signin_failed_with, expected.javaClass.simpleName)
            }
            runOnUiThread {
                Toast.makeText(
                    this,
                    failure ?: getString(R.string.spotify_connected_toast),
                    Toast.LENGTH_LONG,
                ).show()
                openSettings()
            }
        }.start()
    }

    private fun showProgress() {
        val view = TextView(this).apply {
            text = getString(R.string.spotify_connecting)
            setTextColor(judePalette.textPrimary)
            textSize = 15f
            gravity = Gravity.CENTER
            typeface = judeType.bodyStrong
        }
        setContentView(view)
    }

    private fun openSettings() {
        startActivity(
            Intent(this, MainActivity::class.java)
                .putExtra(JudeRouteNames.EXTRA_ROUTE, "integrations")
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
        finish()
    }
}

