package dev.jude.assistant

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import dev.jude.assistant.databinding.ActivityDevicesBinding
import java.time.ZoneId
import java.util.Locale

/**
 * Settings → Devices: the phones the laptop has paired, when each was created and last seen, and
 * a marker on this phone's own row. Tokens never reach this screen.
 *
 * Rotating this phone's token uses the existing `POST /devices/{id}/rotate` flow and stores the
 * returned token before anything else uses it. Revoking another device is admin-only and stays on
 * the laptop, so no revoke button exists here; the screen says so.
 */
class DevicesActivity : JudeActivity() {

    private lateinit var binding: ActivityDevicesBinding
    private lateinit var views: SettingsViews

    private var devices: List<PairedDevice>? = null
    private var error: String? = null
    private var loading = false
    private var generation = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)
        binding = ActivityDevicesBinding.inflate(layoutInflater)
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
        // Pairing or a token rotation can change between visits.
        load()
    }

    private fun load() {
        val pairing = BackendConfig(this).pairing
        if (pairing == null) {
            generation++
            devices = null
            error = null
            loading = false
            render()
            return
        }
        val run = ++generation
        loading = true
        error = null
        render()
        DevicesApi.list(pairing.connection()) { result ->
            runOnUiThread {
                if (isFinishing || isDestroyed || run != generation) return@runOnUiThread
                loading = false
                result.fold(
                    onSuccess = { fetched ->
                        devices = fetched
                        DevicesSummaryCache.write(this, fetched)
                    },
                    onFailure = { failure ->
                        devices = null
                        error = failure.message ?: getString(R.string.devices_failed_unknown)
                    },
                )
                render()
            }
        }
    }

    private fun render() {
        binding.content.removeAllViews()
        val pairing = BackendConfig(this).pairing
        if (pairing == null) {
            views.section(getString(R.string.section_connection))
            views.infoRow(
                getString(R.string.devices_not_paired_title),
                getString(R.string.devices_not_paired_body),
            )
            views.buttonRow(
                getString(R.string.devices_open_connection),
                getString(R.string.devices_open_connection_subtitle),
            ) { startActivity(Intent(this, ConnectionActivity::class.java)) }
            return
        }

        views.section(getString(R.string.devices_section_list))
        val rows = devices?.let {
            DevicesView.rows(
                devices = it,
                currentDeviceId = pairing.deviceId,
                now = System.currentTimeMillis(),
                zone = ZoneId.systemDefault(),
                locale = Locale.getDefault(),
            )
        }
        when {
            error != null -> {
                views.infoRow(getString(R.string.devices_failed_title), error.orEmpty())
                views.buttonRow(
                    getString(R.string.devices_retry),
                    getString(R.string.devices_retry_subtitle),
                ) { load() }
            }
            rows == null -> {
                if (loading) views.paragraph(getString(R.string.devices_loading))
            }
            rows.isEmpty() -> views.paragraph(getString(R.string.devices_empty))
            else -> rows.forEach { row ->
                val title = if (row.current) {
                    getString(R.string.devices_row_current, row.name)
                } else {
                    row.name
                }
                views.infoRow(title, subtitle(row))
            }
        }

        views.section(getString(R.string.devices_section_admin))
        val legacy = pairing.deviceId.isBlank() || pairing.deviceId == DevicesView.LEGACY_ID
        views.buttonRow(
            getString(R.string.devices_rotate_title),
            getString(
                if (legacy) {
                    R.string.devices_rotate_legacy
                } else {
                    R.string.devices_rotate_subtitle
                },
            ),
        ) { confirmRotate(pairing) }
        views.infoRow(
            getString(R.string.devices_revoke_title),
            getString(R.string.devices_revoke_body),
        )
    }

    private fun subtitle(row: DeviceRowView): String {
        val created = row.created.takeIf { it.isNotEmpty() }
            ?.let { getString(R.string.devices_created, it) }
        val seen = row.lastSeen
            ?.let { getString(R.string.devices_last_seen, it) }
            ?: getString(R.string.devices_never_seen)
        val base = listOfNotNull(created, seen).joinToString(" · ")
        return if (row.revoked) base + "\n" + getString(R.string.devices_revoked) else base
    }

    private fun confirmRotate(pairing: BackendPairingState) {
        AlertDialog.Builder(this)
            .setTitle(R.string.devices_rotate_confirm_title)
            .setMessage(R.string.devices_rotate_confirm_body)
            .setPositiveButton(R.string.devices_rotate_action) { _, _ ->
                PairingApi.rotate(pairing) { result ->
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        result.onSuccess { updated ->
                            if (BackendConfig(this).savePairing(updated)) {
                                Toast.makeText(
                                    this,
                                    R.string.devices_rotated,
                                    Toast.LENGTH_SHORT,
                                ).show()
                                load()
                            } else {
                                Toast.makeText(
                                    this,
                                    R.string.devices_rotate_store_failed,
                                    Toast.LENGTH_LONG,
                                ).show()
                            }
                        }.onFailure { failure ->
                            Toast.makeText(
                                this,
                                PairingLogic.describeTransportError(failure),
                                Toast.LENGTH_LONG,
                            ).show()
                        }
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
            .also { judeSkin.applyDialog(it) }
    }
}
