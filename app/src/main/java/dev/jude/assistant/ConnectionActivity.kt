package dev.jude.assistant

import android.os.Build
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import dev.jude.assistant.databinding.ActivityConnectionBinding


/**
 * The phone's link to the laptop: pairing, health, token rotation, and unpairing. Pairing replaces
 * the old build-time shared token with a per-device token stored encrypted on this phone.
 */
class ConnectionActivity : JudeActivity() {

    private lateinit var binding: ActivityConnectionBinding
    private lateinit var views: SettingsViews

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)
        binding = ActivityConnectionBinding.inflate(layoutInflater)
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
        buildContent()
    }

    private fun buildContent() {
        binding.content.removeAllViews()
        val pairing = BackendConfig(this).pairing

        if (pairing == null) {
            views.section("PAIRING")
            views.infoRow(
                "Not paired",
                "This phone has no backend token, so voice and conversation sync are off.",
            )
            views.buttonRow(
                "Pair with laptop",
                "Enter the laptop's host and the code from its log or config/pairing.txt.",
            ) { showPairDialog() }
            views.paragraph(
                "Start the backend on the laptop. If no device is paired yet it prints an " +
                    "8-character code at startup. You can also run POST /pair/code with the " +
                    "bootstrap token to print a fresh code.",
            )
            return
        }

        views.section("PAIRED DEVICE")
        views.infoRow(
            pairing.serverName,
            "${pairing.deviceName.ifBlank { "This phone" }} · ${pairing.baseUrl}",
        )
        val fingerprint = PairingLogic.formatFingerprint(pairing.tlsFingerprint)
        if (fingerprint != null) {
            views.infoRow("TLS certificate pin", fingerprint)
        } else {
            views.paragraph("Plain HTTP. Pair again with an https:// host if the laptop enables TLS.")
        }

        views.section("ACTIONS")
        views.buttonRow("Test connection", "Calls /health with the stored token.") {
            test(pairing)
        }
        views.buttonRow(
            "Rotate token",
            if (pairing.deviceId == "legacy") {
                "Replaces the build-config token with a dedicated device token."
            } else {
                "Issues a new token for this device. The old one stops working immediately."
            },
        ) { confirmRotate(pairing) }
        views.buttonRow(
            "Unpair",
            "Forgets the token on this phone. Revoke it on the laptop to block it there too.",
        ) { confirmUnpair(pairing) }
        views.buttonRow("Pair with another laptop", "Replaces this pairing.") { showPairDialog() }
    }

    // ------------------------------------------------------------------ pairing

    private fun showPairDialog() {
        val existing = BackendConfig(this).pairing
        val host = inputView("host:port or https://host:port").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setText(
                existing?.baseUrl
                    ?.removePrefix("http://")
                    ?.removePrefix("https://")
                    .orEmpty(),
            )
            setSelection(text.length)
        }
        val code = inputView("8-character pairing code").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            filters = arrayOf(InputFilter.AllCaps(), InputFilter.LengthFilter(8))
        }
        val name = inputView("Phone name").apply {
            setText(Build.MODEL.orEmpty().ifBlank { "Android phone" })
            setSelection(text.length)
        }

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        layout.addView(fieldLabel("Laptop host"))
        layout.addView(host)
        layout.addView(fieldLabel("Pairing code"))
        layout.addView(code)
        layout.addView(fieldLabel("This phone's name"))
        layout.addView(name)

        val dialog = AlertDialog.Builder(this)
            .setTitle("Pair with laptop")
            .setView(layout)
            .setPositiveButton("Pair", null)
            .setNegativeButton("Cancel", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val hostText = host.text.toString().trim()
                val codeText = code.text.toString().trim()
                if (PairingLogic.candidates(hostText).isEmpty()) {
                    Toast.makeText(this, "Enter the laptop host, for example 100.64.0.5:8787.", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                if (codeText.length < 6) {
                    Toast.makeText(this, "Enter the 8-character pairing code.", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                dialog.dismiss()
                startPairing(hostText, codeText, name.text.toString().trim())
            }
        }
        dialog.setOnDismissListener { host.clearFocus() }
        dialog.show()
        judeSkin.applyDialog(dialog)
        host.requestFocus()
    }

    private fun startPairing(host: String, code: String, deviceName: String) {
        Toast.makeText(this, "Pairing…", Toast.LENGTH_SHORT).show()
        PairingApi.pair(host, code, deviceName) { result ->
            runOnUiThread {
                result.onSuccess { state ->
                    if (BackendConfig(this).savePairing(state)) {
                        Toast.makeText(this, "Paired with ${state.serverName}.", Toast.LENGTH_SHORT).show()
                        buildContent()
                    } else {
                        Toast.makeText(
                            this,
                            "Could not store the token securely on this phone.",
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                }.onFailure { error ->
                    Toast.makeText(
                        this,
                        PairingLogic.pairFailureMessage(error),
                        Toast.LENGTH_LONG,
                    ).show()
                }
            }
        }
    }

    // ------------------------------------------------------------------ actions

    private fun test(pairing: BackendPairingState) {
        PairingApi.test(pairing.connection()) { result ->
            runOnUiThread {
                result.onSuccess {
                    Toast.makeText(this, "Laptop reachable.", Toast.LENGTH_SHORT).show()
                }.onFailure { error ->
                    if (PairingLogic.isCertificateFailure(error)) {
                        offerNewCertificate(pairing)
                    } else {
                        Toast.makeText(
                            this,
                            PairingLogic.describeTransportError(error),
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                }
            }
        }
    }

    /** Replacing the pin is never automatic: a changed certificate needs an explicit choice. */
    private fun offerNewCertificate(pairing: BackendPairingState) {
        AlertDialog.Builder(this)
            .setTitle("Certificate changed")
            .setMessage(
                "The laptop at ${pairing.baseUrl} presented a different certificate than the one " +
                    "this phone pinned. If you did not reinstall or regenerate the laptop's " +
                    "certificate, do not continue.",
            )
            .setPositiveButton("Trust new certificate") { _, _ ->
                PairingApi.fetchFingerprint(pairing.baseUrl) { result ->
                    runOnUiThread {
                        result.onSuccess { fingerprint ->
                            BackendConfig(this).updateFingerprint(fingerprint)
                            Toast.makeText(this, "New certificate trusted.", Toast.LENGTH_SHORT).show()
                            buildContent()
                        }.onFailure { error ->
                            Toast.makeText(
                                this,
                                PairingLogic.describeTransportError(error),
                                Toast.LENGTH_LONG,
                            ).show()
                        }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
            .also { judeSkin.applyDialog(it) }
    }

    private fun confirmRotate(pairing: BackendPairingState) {
        AlertDialog.Builder(this)
            .setTitle("Rotate token?")
            .setMessage(
                "This phone gets a new token and the current one stops working immediately. " +
                    "Other copies of the token must pair again.",
            )
            .setPositiveButton("Rotate") { _, _ ->
                PairingApi.rotate(pairing) { result ->
                    runOnUiThread {
                        result.onSuccess { updated ->
                            if (BackendConfig(this).savePairing(updated)) {
                                Toast.makeText(this, "Token rotated.", Toast.LENGTH_SHORT).show()
                                buildContent()
                            } else {
                                Toast.makeText(
                                    this,
                                    "The new token could not be stored securely.",
                                    Toast.LENGTH_LONG,
                                ).show()
                            }
                        }.onFailure {
                            Toast.makeText(
                                this,
                                PairingLogic.describeTransportError(it),
                                Toast.LENGTH_LONG,
                            ).show()
                        }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
            .also { judeSkin.applyDialog(it) }
    }

    private fun confirmUnpair(pairing: BackendPairingState) {
        val revokeHint = if (pairing.deviceId == "legacy") {
            ""
        } else {
            " It stays valid on the laptop until you revoke it with DELETE /devices/${pairing.deviceId}."
        }
        AlertDialog.Builder(this)
            .setTitle("Unpair this phone?")
            .setMessage("Jude will stop connecting to ${pairing.serverName}.$revokeHint")
            .setPositiveButton("Unpair") { _, _ ->
                DeviceBridgeService.stop(this)
                BackendConfig(this).clear()
                Toast.makeText(this, "Unpaired.", Toast.LENGTH_SHORT).show()
                buildContent()
            }
            .setNegativeButton("Cancel", null)
            .show()
            .also { judeSkin.applyDialog(it) }
    }

    // ------------------------------------------------------------------ input

    private fun inputView(hintText: String): EditText = EditText(this).apply {
        hint = hintText
        setSingleLine()
        setTextColor(judePalette.textPrimary)
        setHintTextColor(judePalette.textMuted)
        typeface = judeType.body
        background = judeSkin.input()
        setPadding(dp(14), dp(10), dp(14), dp(10))
    }

    private fun fieldLabel(text: String): TextView = TextView(this).apply {
        this.text = text
        setTextColor(judePalette.textSecondary)
        textSize = 12f
        typeface = judeType.body
        setPadding(0, dp(12), 0, dp(4))
        gravity = Gravity.START
    }

    private fun dp(value: Int): Int = views.dp(value)
}
