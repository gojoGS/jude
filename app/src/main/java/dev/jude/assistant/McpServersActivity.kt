package dev.jude.assistant

import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import dev.jude.assistant.databinding.ActivityMcpServersBinding

/**
 * Settings → Tools: remote MCP servers kept on the laptop.
 *
 * The screen lists each server with its state and an enable switch, adds and edits through a small
 * form, deletes with confirmation, and offers the explicit restart that loads a changed list into
 * the agent already running. A stored token is never shown; only "Token saved" is.
 */
class McpServersActivity : JudeActivity() {

    private lateinit var binding: ActivityMcpServersBinding
    private lateinit var views: SettingsViews

    private var servers: List<McpServerRow>? = null
    private var error: String? = null
    private var loading = false
    private var generation = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)
        binding = ActivityMcpServersBinding.inflate(layoutInflater)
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
        // A previous visit or another phone can change the list between visits.
        load()
    }

    private fun load() {
        val pairing = BackendConfig(this).pairing
        if (pairing == null) {
            generation++
            servers = null
            error = null
            loading = false
            render()
            return
        }
        val run = ++generation
        loading = true
        error = null
        render()
        McpServersApi.list(pairing.connection()) { result ->
            runOnUiThread {
                if (isFinishing || isDestroyed || run != generation) return@runOnUiThread
                loading = false
                result.fold(
                    onSuccess = { fetched -> servers = fetched },
                    onFailure = { failure ->
                        servers = null
                        error = failure.message ?: getString(R.string.mcp_failed_unknown)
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
                getString(R.string.mcp_not_paired_title),
                getString(R.string.mcp_not_paired_body),
            )
            views.buttonRow(
                getString(R.string.mcp_open_connection),
                getString(R.string.mcp_open_connection_subtitle),
            ) { startActivity(Intent(this, ConnectionActivity::class.java)) }
            return
        }

        views.section(getString(R.string.mcp_section_servers))
        views.buttonRow(
            getString(R.string.mcp_add_title),
            getString(R.string.mcp_add_subtitle),
        ) { showForm(null) }

        when {
            error != null -> {
                views.infoRow(getString(R.string.mcp_failed_title), error.orEmpty())
                views.buttonRow(
                    getString(R.string.mcp_retry),
                    getString(R.string.mcp_retry_subtitle),
                ) { load() }
            }
            servers == null -> {
                if (loading) views.paragraph(getString(R.string.mcp_loading))
            }
            servers.orEmpty().isEmpty() -> views.paragraph(getString(R.string.mcp_empty))
            else -> servers.orEmpty().forEach(::serverRows)
        }

        views.section(getString(R.string.mcp_section_restart))
        views.buttonRow(
            getString(R.string.mcp_restart_title),
            getString(R.string.mcp_restart_subtitle),
        ) { restart() }
        views.paragraph(getString(R.string.mcp_restart_note))
    }

    private fun serverRows(server: McpServerRow) {
        views.switchRow(
            server.name,
            subtitle(server),
            server.enabled,
        ) { checked -> if (checked != server.enabled) setEnabled(server, checked) }
        views.buttonRow(
            getString(R.string.mcp_edit_title),
            getString(R.string.mcp_edit_subtitle),
        ) { showForm(server) }
        views.buttonRow(
            getString(R.string.mcp_delete_title),
            getString(R.string.mcp_delete_subtitle),
        ) { confirmDelete(server) }
    }

    private fun subtitle(server: McpServerRow): String {
        val state = when {
            !server.enabled -> getString(R.string.mcp_state_off)
            server.connected -> resources.getQuantityString(
                R.plurals.mcp_state_connected,
                server.toolCount,
                server.toolCount,
            )
            else -> getString(R.string.mcp_state_not_connected)
        }
        val token = if (server.hasToken) {
            getString(R.string.mcp_token_saved)
        } else {
            getString(R.string.mcp_no_token)
        }
        return listOf(server.url, state, token).joinToString(" · ")
    }

    private fun setEnabled(server: McpServerRow, enabled: Boolean) {
        val pairing = BackendConfig(this).pairing ?: return
        McpServersApi.update(pairing.connection(), server.id, enabled = enabled) { result ->
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                result.fold(
                    onSuccess = { load() },
                    onFailure = { failure ->
                        Toast.makeText(
                            this,
                            failure.message ?: getString(R.string.mcp_toggle_failed),
                            Toast.LENGTH_LONG,
                        ).show()
                        // Put the switch back where the saved state says it belongs.
                        render()
                    },
                )
            }
        }
    }

    private fun showForm(existing: McpServerRow?) {
        val form = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            setPadding(dp(24), dp(8), dp(24), 0)
        }
        val name = field(
            form,
            getString(R.string.mcp_form_name),
            existing?.name.orEmpty(),
            getString(R.string.mcp_form_name_hint),
            password = false,
        )
        val url = field(
            form,
            getString(R.string.mcp_form_url),
            existing?.url.orEmpty(),
            getString(R.string.mcp_form_url_hint),
            password = false,
        )
        val tokenHint = if (existing?.hasToken == true) {
            getString(R.string.mcp_form_token_edit)
        } else {
            getString(R.string.mcp_form_token_new)
        }
        val token = field(form, getString(R.string.mcp_form_token), "", tokenHint, password = true)

        val dialog = AlertDialog.Builder(this)
            .setTitle(
                if (existing == null) {
                    R.string.mcp_add_title
                } else {
                    R.string.mcp_edit_title
                },
            )
            .setView(form)
            .setPositiveButton(R.string.mcp_save, null)
            .setNegativeButton(R.string.mcp_cancel, null)
            .create()
        dialog.setOnShowListener {
            val save = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            save.setOnClickListener { submit(dialog, existing, name, url, token, save) }
        }
        dialog.show()
        judeSkin.applyDialog(dialog)
    }

    private fun submit(
        dialog: AlertDialog,
        existing: McpServerRow?,
        nameField: EditText,
        urlField: EditText,
        tokenField: EditText,
        save: android.widget.Button,
    ) {
        val name = nameField.text.toString().trim()
        val url = urlField.text.toString().trim()
        val token = tokenField.text.toString().trim().takeIf { it.isNotEmpty() }
        if (name.isEmpty() || url.isEmpty()) {
            Toast.makeText(this, R.string.mcp_form_required, Toast.LENGTH_LONG).show()
            return
        }
        val pairing = BackendConfig(this).pairing ?: return
        save.isEnabled = false
        val callback: (Result<McpServerRow>) -> Unit = { result ->
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                result.fold(
                    onSuccess = {
                        Toast.makeText(this, R.string.mcp_saved, Toast.LENGTH_SHORT).show()
                        dialog.dismiss()
                        load()
                    },
                    onFailure = { failure ->
                        save.isEnabled = true
                        Toast.makeText(
                            this,
                            failure.message ?: getString(R.string.mcp_save_failed),
                            Toast.LENGTH_LONG,
                        ).show()
                    },
                )
            }
        }
        if (existing == null) {
            McpServersApi.add(pairing.connection(), name, url, token, callback)
        } else {
            McpServersApi.update(
                pairing.connection(),
                existing.id,
                name = name,
                url = url,
                token = token,
                callback = callback,
            )
        }
    }

    private fun confirmDelete(server: McpServerRow) {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.mcp_delete_confirm_title, server.name))
            .setMessage(R.string.mcp_delete_confirm_body)
            .setPositiveButton(R.string.mcp_delete_action) { _, _ -> delete(server) }
            .setNegativeButton(R.string.mcp_cancel, null)
            .show()
            .also { judeSkin.applyDialog(it) }
    }

    private fun delete(server: McpServerRow) {
        val pairing = BackendConfig(this).pairing ?: return
        McpServersApi.delete(pairing.connection(), server.id) { result ->
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                result.fold(
                    onSuccess = {
                        Toast.makeText(this, R.string.mcp_deleted, Toast.LENGTH_SHORT).show()
                        load()
                    },
                    onFailure = { failure ->
                        Toast.makeText(
                            this,
                            failure.message ?: getString(R.string.mcp_delete_failed),
                            Toast.LENGTH_LONG,
                        ).show()
                    },
                )
            }
        }
    }

    private fun restart() {
        val pairing = BackendConfig(this).pairing ?: return
        McpServersApi.restart(pairing.connection()) { result ->
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                result.fold(
                    onSuccess = { message -> Toast.makeText(this, message, Toast.LENGTH_LONG).show() },
                    onFailure = { failure ->
                        Toast.makeText(
                            this,
                            getString(R.string.mcp_restart_failed, failure.message.orEmpty()),
                            Toast.LENGTH_LONG,
                        ).show()
                    },
                )
            }
        }
    }

    /** One labeled field; the token uses a password input and never starts filled. */
    private fun field(
        container: LinearLayout,
        label: String,
        value: String,
        hint: String,
        password: Boolean,
    ): EditText {
        container.addView(
            TextView(this).apply {
                text = label
                setTextColor(judePalette.textMuted)
                textSize = 11f
                typeface = judeType.ui
                setPadding(0, dp(10), 0, 0)
            },
        )
        return EditText(this).apply {
            setText(value)
            this.hint = hint
            inputType = InputType.TYPE_CLASS_TEXT or
                (if (password) InputType.TYPE_TEXT_VARIATION_PASSWORD else 0)
            setSingleLine()
            textSize = 14f
            typeface = judeType.body
            setTextColor(judePalette.textPrimary)
            setHintTextColor(judePalette.textMuted)
        }.also(container::addView)
    }
}
