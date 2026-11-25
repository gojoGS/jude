package dev.jude.assistant

import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import dev.jude.assistant.databinding.ActivitySettingsBinding

/**
 * Model and tool-step settings backed by the Jude backend. The model is applied to each live
 * session before its next prompt; the step limit is written to the workspace agent config and
 * picked up by OpenCode for new sessions.
 */
class AssistantSettingsActivity : JudeActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private lateinit var views: SettingsViews

    private val backend by lazy {
        JudeBackend(BuildConfig.BACKEND_URL, BuildConfig.BACKEND_TOKEN)
    }

    private var settings: AssistantSettings? = null
    private var loading = true
    private var error: String? = null
    private var query = ""
    private var busy = false
    private var loadGeneration = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        views = SettingsViews(
            this,
            binding.root,
            binding.header,
            binding.title,
            binding.back,
            binding.content,
        )
        binding.title.text = "Model & limits"
    }

    override fun onResume() {
        super.onResume()
        load()
    }

    private fun load() {
        loading = true
        error = null
        buildContent()
        val generation = ++loadGeneration
        backend.assistantSettings { result ->
            runOnUiThread {
                if (isFinishing || isDestroyed || generation != loadGeneration) return@runOnUiThread
                loading = false
                result.fold(
                    onSuccess = { settings = it },
                    onFailure = {
                        settings = null
                        error = it.message ?: "could not reach the backend"
                    },
                )
                buildContent()
            }
        }
    }

    private fun buildContent() {
        binding.content.removeAllViews()
        views.section("MODEL")

        if (loading) {
            views.paragraph("Loading the model list from OpenCode…")
            return
        }
        val current = settings
        if (current == null) {
            views.infoRow("Settings unavailable", error ?: "The backend is not configured.")
            views.buttonRow("Retry", "Ask the backend again") { load() }
            return
        }

        val effective = current.effectiveModel
        views.infoRow(
            "Current model",
            if (effective == null) {
                "OpenCode's default"
            } else {
                "${effective.id} · ${effective.providerID}" +
                    if (current.model != null) " · saved override" else " · from the agent config"
            },
        )
        if (current.model != null) {
            views.buttonRow(
                "Use the agent's model",
                "Remove the override; the model in opencode.json applies again",
            ) { saveModel(null) }
        }
        views.paragraph(
            "Applies from the next reply. Choosing a model here does not restart the backend. " +
                "Cost is whatever the provider reports; when it reports zero, replies show token " +
                "counts only.",
        )

        if (current.models.isNotEmpty()) {
            views.section("AVAILABLE MODELS")
            val search = EditText(this).apply {
                hint = "Search by name, provider, or id"
                setText(query)
                setSelection(text.length)
                setSingleLine()
                setTextColor(judePalette.textPrimary)
                setHintTextColor(judePalette.textMuted)
                typeface = judeType.body
                background = judeSkin.input()
                setPadding(views.dp(14), views.dp(10), views.dp(14), views.dp(10))
            }
            search.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    query = s?.toString().orEmpty()
                    renderModels()
                }
            })
            binding.content.addView(search)
            val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            container.tag = "models"
            binding.content.addView(container)
            renderModels()
        } else {
            views.paragraph(
                "OpenCode reported no chat models. Check the provider configuration on the host.",
            )
        }

        views.section("STEP LIMIT")
        views.infoRow(
            "Tool steps per turn",
            current.steps?.let { "$it steps" } ?: "OpenCode's default (not set in the agent config)",
        )
        views.buttonRow(
            "Change step limit",
            "1–50. Applies to new sessions; OpenCode reloads the workspace config.",
        ) { showStepsDialog(current.steps) }
        views.paragraph(
            "A step is one agentic model iteration before OpenCode forces a text-only answer.",
        )
        if (busy) views.paragraph("Saving…")
    }

    private fun renderModels() {
        val current = settings ?: return
        val container = binding.content.findViewWithTag<LinearLayout>("models") ?: return
        container.removeAllViews()
        val needle = query.trim()
        val filtered = current.models.filter { option ->
            needle.isEmpty() ||
                option.name.contains(needle, ignoreCase = true) ||
                option.id.contains(needle, ignoreCase = true) ||
                option.providerID.contains(needle, ignoreCase = true)
        }
        if (filtered.isEmpty()) {
            container.addView(
                TextView(this).apply {
                    text = "No models match \"$needle\"."
                    setTextColor(judePalette.textSecondary)
                    textSize = 12f
                    typeface = judeType.body
                    setPadding(0, views.dp(10), 0, views.dp(4))
                },
            )
            return
        }
        val effective = current.effectiveModel
        val sorted = filtered.sortedWith(
            compareByDescending<ModelOption> {
                effective != null && it.providerID == effective.providerID && it.id == effective.id
            }
                .thenBy { providerRank(it.providerID) }
                .thenBy { it.name.lowercase() },
        )
        val limit = if (needle.isEmpty()) 120 else 160
        sorted.take(limit).forEach { option ->
            val isCurrent = effective != null &&
                option.providerID == effective.providerID && option.id == effective.id
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, views.dp(9), 0, views.dp(9))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    if (isCurrent) return@setOnClickListener
                    if (busy) {
                        Toast.makeText(this@AssistantSettingsActivity, "Saving…", Toast.LENGTH_SHORT)
                            .show()
                    } else {
                        saveModel(ModelSelection(option.providerID, option.id))
                    }
                }
            }
            val selectable = android.util.TypedValue()
            if (theme.resolveAttribute(android.R.attr.selectableItemBackground, selectable, true)) {
                row.setBackgroundResource(selectable.resourceId)
            }
            row.addView(
                TextView(this).apply {
                    text = option.name
                    setTextColor(if (isCurrent) judePalette.link else judePalette.textPrimary)
                    textSize = 15f
                    typeface = judeType.bodyStrong
                },
            )
            row.addView(
                TextView(this).apply {
                    text = "${providerLabel(option.providerID)} · ${option.id}" +
                        if (isCurrent) " · Current" else ""
                    setTextColor(judePalette.textSecondary)
                    textSize = 12f
                    typeface = judeType.body
                    setPadding(0, views.dp(2), 0, 0)
                },
            )
            container.addView(row)
        }
        if (sorted.size > limit) {
            container.addView(
                TextView(this).apply {
                    text = "Showing ${minOf(limit, sorted.size)} of ${sorted.size}. " +
                        "Type above to narrow the list."
                    setTextColor(judePalette.textMuted)
                    textSize = 11f
                    typeface = judeType.ui
                    setPadding(0, views.dp(8), 0, views.dp(4))
                },
            )
        }
    }

    private fun saveModel(selection: ModelSelection?) {
        if (busy) return
        busy = true
        buildContent()
        backend.setAssistantModel(selection) { result ->
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                busy = false
                result.fold(
                    onSuccess = {
                        settings = it
                        Toast.makeText(
                            this,
                            if (selection == null) "Using the agent's model" else "Model updated",
                            Toast.LENGTH_SHORT,
                        ).show()
                    },
                    onFailure = {
                        Toast.makeText(this, it.message ?: "Could not change the model", Toast.LENGTH_LONG)
                            .show()
                    },
                )
                buildContent()
            }
        }
    }

    private fun showStepsDialog(currentSteps: Int?) {
        val input = EditText(this).apply {
            setText(currentSteps?.toString().orEmpty())
            hint = "1 to 50"
            inputType = InputType.TYPE_CLASS_NUMBER
            setSingleLine()
            setTextColor(judePalette.textPrimary)
            setHintTextColor(judePalette.textMuted)
            typeface = judeType.body
            background = judeSkin.input()
            setPadding(views.dp(14), views.dp(10), views.dp(14), views.dp(10))
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Tool step limit")
            .setMessage("How many agent iterations may one turn use? Enter 1 to 50.")
            .setView(input, views.dp(24), views.dp(4), views.dp(24), 0)
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val value = input.text.toString().trim().toIntOrNull()
                if (value == null || value !in 1..50) {
                    input.error = "Enter a number from 1 to 50"
                    return@setOnClickListener
                }
                if (busy) return@setOnClickListener
                busy = true
                backend.setAssistantSteps(value) { result ->
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        busy = false
                        result.fold(
                            onSuccess = {
                                settings = it
                                dialog.dismiss()
                                buildContent()
                                Toast.makeText(this, "Step limit updated", Toast.LENGTH_SHORT).show()
                            },
                            onFailure = {
                                Toast.makeText(this, it.message ?: "Could not save the step limit", Toast.LENGTH_LONG)
                                    .show()
                            },
                        )
                    }
                }
            }
        }
        dialog.setOnDismissListener { input.clearFocus() }
        dialog.show()
        judeSkin.applyDialog(dialog)
        input.requestFocus()
    }

    private fun providerRank(providerID: String): Int = when (providerID) {
        "opencode-go" -> 0
        "opencode" -> 1
        "openrouter" -> 2
        else -> 3
    }

    private fun providerLabel(providerID: String): String = when (providerID) {
        "opencode-go" -> "OpenCode Go"
        "opencode" -> "OpenCode"
        "openrouter" -> "OpenRouter"
        else -> providerID
    }
}
