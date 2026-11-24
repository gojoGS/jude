package dev.jude.assistant

import android.content.Intent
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

        views.section(getString(R.string.section_spotify))
        views.buttonRow(getString(R.string.spotify), spotifySummary()) { showSpotifySetup() }
        if (SpotifyAuth.configured()) {
            if (SpotifyAuth.isConnected(this)) {
                views.buttonRow(
                    getString(R.string.spotify_disconnect_title),
                    getString(R.string.spotify_disconnect_subtitle),
                ) { disconnectSpotify() }
            } else {
                views.buttonRow(
                    getString(R.string.spotify_connect_title),
                    getString(R.string.spotify_connect_subtitle),
                ) { connectSpotify() }
            }
        } else {
            views.paragraph(spotifySetupText())
        }

        views.section(getString(R.string.section_backend))
        val connection = BackendConfig(this).connection
        views.buttonRow(
            getString(R.string.backend_settings_title),
            backendSummary(connection),
        ) {
            startActivity(Intent(this, BackendSettingsActivity::class.java))
        }
        views.paragraph(getString(R.string.integrations_backend_note))

        views.section(getString(R.string.section_workspace))
        views.infoRow(
            getString(R.string.integrations_workspace_title),
            getString(R.string.integrations_workspace_subtitle),
        )
        views.paragraph(getString(R.string.integrations_workspace_covers))
        if (!connection.isConfigured) {
            views.paragraph(getString(R.string.integrations_workspace_needs_backend))
        }
        views.paragraph(getString(R.string.integrations_workspace_writes))
    }

    // ----------------------------------------------------------------- spotify

    private fun spotifySummary(): String = getString(
        when {
            !SpotifyAuth.configured() -> R.string.spotify_summary_unconfigured
            SpotifyAuth.isConnected(this) -> R.string.spotify_summary_connected
            else -> R.string.spotify_summary_disconnected
        },
    )

    private fun spotifySetupText(): String = getString(R.string.spotify_setup_text)

    private fun showSpotifySetup() {
        val message = when {
            !SpotifyAuth.configured() -> spotifySetupText()
            SpotifyAuth.isConnected(this) ->
                getString(R.string.spotify_setup_connected)
            else ->
                getString(R.string.spotify_setup_not_connected)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.spotify)
            .setMessage(message)
            .setPositiveButton(R.string.close, null)
            .show()
            .also { judeSkin.applyDialog(it) }
    }

    private fun connectSpotify() {
        try {
            startActivity(SpotifyAuth.authIntent(this))
        } catch (e: SpotifyAuthException) {
            Toast.makeText(this, e.message, Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(
                this,
                getString(R.string.toast_spotify_no_browser),
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    private fun disconnectSpotify() {
        SpotifyAuth.disconnect(this)
        Toast.makeText(
            this,
            getString(R.string.toast_spotify_disconnected),
            Toast.LENGTH_SHORT,
        ).show()
        buildContent()
    }

    private fun backendSummary(connection: BackendConnection): String = when {
        connection.isConfigured && connection.source == BackendSource.SAVED ->
            getString(R.string.backend_summary_saved, connection.url)
        connection.isConfigured ->
            getString(R.string.backend_summary_default, connection.url)
        connection.source == BackendSource.SAVED ->
            getString(R.string.backend_summary_blank)
        else -> getString(R.string.backend_summary_none)
    }
}

