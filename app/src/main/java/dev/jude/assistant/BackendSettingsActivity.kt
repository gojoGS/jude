package dev.jude.assistant

import android.os.Bundle
import android.text.InputType
import android.widget.EditText
import android.widget.Toast
import dev.jude.assistant.databinding.ActivityBackendSettingsBinding

/**
 * Focused editor for the runtime backend endpoint. Saved values override the build defaults,
 * which is what lets a release build connect without being rebuilt.
 */
class BackendSettingsActivity : JudeActivity() {

    private lateinit var binding: ActivityBackendSettingsBinding
    private lateinit var views: SettingsViews
    private lateinit var config: BackendConfig
    private lateinit var urlField: EditText
    private lateinit var tokenField: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)
        binding = ActivityBackendSettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        views = SettingsViews(
            this,
            binding.root,
            binding.header,
            binding.title,
            binding.back,
            binding.content,
        )
        config = BackendConfig(this)
        buildContent()
    }

    private fun buildContent() {
        binding.content.removeAllViews()
        val connection = config.connection

        views.section(getString(R.string.section_connection))
        views.infoRow(getString(R.string.settings_backend_source), sourceLabel(connection))
        urlField = views.textField(
            label = getString(R.string.settings_backend_url_label),
            value = connection.url,
            hint = getString(R.string.settings_backend_url_hint),
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI,
        )
        tokenField = views.textField(
            label = getString(R.string.settings_backend_token_label),
            value = connection.token,
            hint = getString(R.string.settings_backend_token_hint),
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
        )
        views.buttonRow(
            getString(R.string.settings_backend_save),
            getString(R.string.settings_backend_save_subtitle),
        ) { save() }
        views.buttonRow(
            getString(R.string.settings_backend_test),
            getString(R.string.settings_backend_test_subtitle),
        ) { test() }

        if (!connection.isConfigured) {
            views.paragraph(getString(R.string.settings_backend_release_note))
        }
        views.paragraph(getString(R.string.settings_backend_token_note))
    }

    private fun sourceLabel(connection: BackendConnection): String = getString(
        when {
            connection.source == BackendSource.SAVED && connection.isConfigured ->
                R.string.settings_backend_source_saved
            connection.source == BackendSource.SAVED ->
                R.string.settings_backend_source_saved_incomplete
            connection.isConfigured -> R.string.settings_backend_source_default
            else -> R.string.settings_backend_source_none
        },
    )

    private fun save() {
        when (val result = config.save(urlField.text.toString(), tokenField.text.toString())) {
            is BackendSaveResult.Saved -> {
                buildContent()
                toast(R.string.backend_settings_saved)
            }
            is BackendSaveResult.InvalidUrl -> toast(urlProblemRes(result.problem))
            BackendSaveResult.MissingToken -> toast(R.string.backend_settings_missing_token)
        }
    }

    private fun test() {
        val token = tokenField.text.toString().trim()
        when (val url = BackendUrl.normalize(urlField.text.toString(), allowHttp = BuildConfig.DEBUG)) {
            is BackendUrlResult.Invalid -> {
                toast(urlProblemRes(url.problem))
                return
            }
            is BackendUrlResult.Valid -> {
                if (token.isEmpty()) {
                    toast(R.string.backend_settings_missing_token)
                    return
                }
                toast(R.string.backend_settings_testing)
                BackendConfig.probe(url.url, token) { reachable ->
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        toast(
                            if (reachable) {
                                R.string.backend_settings_test_ok
                            } else {
                                R.string.backend_settings_test_failed
                            },
                        )
                    }
                }
            }
        }
    }

    private fun urlProblemRes(problem: BackendUrlProblem): Int = when (problem) {
        BackendUrlProblem.BLANK -> R.string.backend_settings_blank_url
        BackendUrlProblem.MALFORMED -> R.string.backend_settings_bad_url
        BackendUrlProblem.INSECURE -> R.string.backend_settings_insecure_url
    }

    private fun toast(messageRes: Int) {
        Toast.makeText(this, getString(messageRes), Toast.LENGTH_LONG).show()
    }
}
