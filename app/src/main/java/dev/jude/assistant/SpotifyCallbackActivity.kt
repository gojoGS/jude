package dev.jude.assistant

import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

/**
 * Receives `jude://spotify-callback` from the browser, validates the OAuth state, exchanges the
 * code on a background thread, then returns to Settings, Integrations. The tokens go straight into
 * the Keystore-backed store; this screen never displays or logs them.
 */
class SpotifyCallbackActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val data = intent?.data
        if (data == null || data.scheme != "jude" || data.host != "spotify-callback") {
            finish()
            return
        }
        val error = data.getQueryParameter("error").orEmpty()
        if (error.isNotEmpty()) {
            Toast.makeText(this, "Spotify sign-in was cancelled.", Toast.LENGTH_LONG).show()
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
                e.message ?: "Spotify sign-in failed."
            } catch (e: Exception) {
                "Spotify sign-in failed: ${e.javaClass.simpleName}."
            }
            runOnUiThread {
                Toast.makeText(
                    this,
                    failure ?: "Spotify connected.",
                    Toast.LENGTH_LONG,
                ).show()
                openSettings()
            }
        }.start()
    }

    private fun showProgress() {
        val view = TextView(this).apply {
            text = "Connecting Spotify…"
            setTextColor(getColor(R.color.text_primary))
            textSize = 15f
            gravity = Gravity.CENTER
            typeface = resources.getFont(R.font.poppins_medium)
        }
        setContentView(view)
    }

    private fun openSettings() {
        startActivity(
            Intent(this, IntegrationsActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
        finish()
    }
}
