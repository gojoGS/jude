package dev.jude.assistant

import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import dev.jude.assistant.databinding.ActivityIntegrationsBinding

/** External services: Spotify on the phone and Google Workspace through the laptop backend. */
class IntegrationsActivity : JudeActivity() {

    private lateinit var binding: ActivityIntegrationsBinding
    private lateinit var views: SettingsViews

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)
        binding = ActivityIntegrationsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        views = SettingsViews(
            this,
            binding.root,
            binding.header,
            binding.title,
            binding.back,
            binding.content,
        )
    }

    override fun onResume() {
        super.onResume()
        // The Spotify callback returns here, so rebuild after the browser round trip.
        buildContent()
    }

    private fun buildContent() {
        binding.content.removeAllViews()

        views.section("SPOTIFY")
        views.buttonRow("Spotify", spotifySummary()) { showSpotifySetup() }
        if (SpotifyAuth.configured()) {
            if (SpotifyAuth.isConnected(this)) {
                views.buttonRow(
                    "Disconnect Spotify",
                    "Forget the Spotify tokens stored on this phone.",
                ) { disconnectSpotify() }
            } else {
                views.buttonRow(
                    "Connect Spotify",
                    "Opens Spotify's sign-in page in your browser. Jude never sees your password.",
                ) { connectSpotify() }
            }
        } else {
            views.paragraph(spotifySetupText())
        }

        views.section("GOOGLE WORKSPACE")
        views.infoRow(
            "Workspace reads",
            "Handled by the Jude backend on your laptop through your workspace MCP.",
        )
        views.paragraph("Calendar, Gmail, Contacts, Drive, and Docs are covered.")
        views.paragraph(
            if (backendConfigured()) {
                "Backend paired. Google Workspace tools are available through the laptop."
            } else {
                "Backend not paired. Open Settings → Connection to pair this phone."
            },
        )
        views.paragraph("Writes (send mail, manage events, create docs) always ask first.")
    }

    // ----------------------------------------------------------------- spotify

    private fun spotifySummary(): String {
        if (!SpotifyAuth.configured()) {
            return "NOT CONFIGURED · No spotify.clientId in local.properties. Tap for setup steps."
        }
        return if (SpotifyAuth.isConnected(this)) {
            "CONNECTED · Search, playback, and the current track."
        } else {
            "NOT CONNECTED · Tap Connect Spotify to sign in."
        }
    }

    private fun spotifySetupText(): String = buildString {
        append("To connect Spotify:\n")
        append("1. Open developer.spotify.com/dashboard and log in.\n")
        append("2. Create an app; the name and description can be anything.\n")
        append("3. Add this exact redirect URI: jude://spotify-callback\n")
        append("4. Copy the app's Client ID.\n")
        append("5. Add spotify.clientId=<client id> to local.properties and rebuild Jude.\n")
        append("\nPlayback control needs Spotify Premium. Without a client ID, Spotify search ")
        append("still opens the installed Spotify app.")
    }

    private fun showSpotifySetup() {
        val message = when {
            !SpotifyAuth.configured() -> spotifySetupText()
            SpotifyAuth.isConnected(this) ->
                "Spotify is connected. Jude can search, start, pause, and skip playback, and read " +
                    "the current track. Tap Disconnect to forget the stored tokens."
            else ->
                "The client ID is configured. Tap Connect Spotify and approve access in the " +
                    "browser. The redirect returns to Jude automatically."
        }
        AlertDialog.Builder(this)
            .setTitle("Spotify")
            .setMessage(message)
            .setPositiveButton("Close", null)
            .show()
            .also { judeSkin.applyDialog(it) }
    }

    private fun connectSpotify() {
        try {
            startActivity(SpotifyAuth.authIntent(this))
        } catch (e: SpotifyAuthException) {
            Toast.makeText(this, e.message, Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "No browser is available to open Spotify sign-in.", Toast.LENGTH_LONG).show()
        }
    }

    private fun disconnectSpotify() {
        SpotifyAuth.disconnect(this)
        Toast.makeText(this, "Spotify disconnected.", Toast.LENGTH_SHORT).show()
        buildContent()
    }

    private fun backendConfigured(): Boolean = BackendPairing.isPaired(this)
}

