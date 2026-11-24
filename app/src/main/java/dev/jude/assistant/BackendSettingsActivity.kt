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

        views.section("CONNECTION")
        views.infoRow("Source", sourceLabel(connection))
        urlField = views.textField(
            label = "Backend URL",
            value = connection.url,
            hint = "https://laptop.example:8443",
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI,
        )
        tokenField = views.textField(
            label = "Token",
            value = connection.token,
            hint = "Paste the token from the laptop",
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
        )
        views.buttonRow(
            "Save",
            "Stores the URL and token on this phone. Saving two blank fields restores the build default.",
        ) { save() }
        views.buttonRow(
            "Test connection",
            "Calls /health with the values above. Nothing is saved.",
        ) { test() }

        if (!connection.isConfigured) {
            views.paragraph(
                "A release build ships without an endpoint. Enter the URL and token your " +
                    "laptop prints; they are stored on this phone only.",
            )
        }
        views.paragraph("The token is never logged, shown in a toast, or copied.")
    }

    private fun sourceLabel(connection: BackendConnection): String = when {
        connection.source == BackendSource.SAVED && connection.isConfigured ->
            "Saved on this phone"
        connection.source == BackendSource.SAVED -> "Saved on this phone, but incomplete"
        connection.isConfigured -> "Build default (local.properties)"
        else -> "Not configured"
    }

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
