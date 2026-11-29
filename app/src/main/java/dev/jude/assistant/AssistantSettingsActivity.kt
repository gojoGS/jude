package dev.jude.assistant

import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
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
        JudeBackend(BackendConfig(this).connection)
    }

    private var settings: AssistantSettings? = null
    private var loading = true
    private var error: String? = null
    private var query = ""
    private var busy = false
    private var loadGeneration = 0

    /** Typed text survives a save failure, so the user does not retype it. */
    private var instructionsDraft: String? = null
    private var instructionsError: String? = null

    private companion object {
        const val MAX_INSTRUCTIONS = 2_000
    }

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
        instructionsDraft = null
        instructionsError = null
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
            "Applies from the next reply. Choosing a model here does not restart the backend.",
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

        views.section("STANDING INSTRUCTIONS")
        views.paragraph(
            "Preferences for every conversation, applied from your next reply. " +
                "This is not a place for rules that override safety.",
        )
        instructionsError?.let { message ->
            TextView(this).apply {
                text = message
                setTextColor(judePalette.danger)
                textSize = 12f
                typeface = judeType.body
                setPadding(0, views.dp(6), 0, views.dp(4))
            }.also { binding.content.addView(it) }
        }
        val instructionsField = EditText(this).apply {
            val value = instructionsDraft ?: current.instructions
            setText(value)
            setSelection(text.length)
            hint = "For example: call me Barth, keep replies under two sentences"
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setSingleLine(false)
            minLines = 4
            gravity = Gravity.TOP or Gravity.START
            textSize = 14f
            typeface = judeType.body
            setTextColor(judePalette.textPrimary)
            setHintTextColor(judePalette.textMuted)
            background = judeSkin.input()
            setPadding(views.dp(14), views.dp(10), views.dp(14), views.dp(10))
        }
        binding.content.addView(instructionsField)
        val count = TextView(this).apply {
            text = "${instructionsField.text.length} / $MAX_INSTRUCTIONS"
            setTextColor(judePalette.textMuted)
            textSize = 11f
            typeface = judeType.ui
            setPadding(0, views.dp(4), 0, 0)
        }
        binding.content.addView(count)
        instructionsField.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val value = s?.toString().orEmpty()
                instructionsDraft = value
                count.text = "${value.length} / $MAX_INSTRUCTIONS"
            }
        })
        views.buttonRow(
            "Save instructions",
            "Applies from your next reply; up to $MAX_INSTRUCTIONS characters.",
        ) { saveInstructions(instructionsField.text.toString()) }
        if (current.instructions.isNotEmpty() || !instructionsField.text.isNullOrEmpty()) {
            views.buttonRow(
                "Clear instructions",
                "Return Jude to the shipped persona for the next reply.",
            ) { saveInstructions("") }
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

    private fun saveInstructions(text: String) {
        if (busy) return
        if (text.length > MAX_INSTRUCTIONS) {
            instructionsError = "Instructions must be at most $MAX_INSTRUCTIONS characters."
            instructionsDraft = text
            buildContent()
            return
        }
        busy = true
        instructionsError = null
        instructionsDraft = text
        buildContent()
        backend.setAssistantInstructions(text) { result ->
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                busy = false
                result.fold(
                    onSuccess = {
                        settings = it
                        instructionsDraft = null
                        instructionsError = null
                        Toast.makeText(
                            this,
                            if (text.isEmpty()) "Instructions cleared" else "Instructions saved",
                            Toast.LENGTH_SHORT,
                        ).show()
                    },
                    onFailure = {
                        instructionsError = it.message ?: "Could not save instructions"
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
