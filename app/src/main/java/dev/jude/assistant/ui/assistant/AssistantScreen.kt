package dev.jude.assistant.ui.assistant

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import dev.jude.assistant.R
import dev.jude.assistant.backend.AssistantSettings
import dev.jude.assistant.backend.ModelOption
import dev.jude.assistant.backend.ModelSelection
import dev.jude.assistant.ui.components.ActionButton
import dev.jude.assistant.ui.components.ActionEmphasis
import dev.jude.assistant.ui.components.ActionRow
import dev.jude.assistant.ui.components.ActionRowKind
import dev.jude.assistant.ui.components.InfoRow
import dev.jude.assistant.ui.components.JudeDialog
import dev.jude.assistant.ui.components.JudeScreen
import dev.jude.assistant.ui.components.Paragraph
import dev.jude.assistant.ui.components.SectionLabel
import dev.jude.assistant.ui.components.TextFieldRow
import dev.jude.assistant.theme.JudeTheme as JudeThemeKind
import dev.jude.assistant.ui.theme.JudeTheme
import dev.jude.assistant.ui.theme.LocalJudeTheme

@Composable
internal fun AssistantScreen(
    state: AssistantUiState,
    onBack: () -> Unit,
    actions: AssistantActions,
) {
    JudeScreen(title = stringResource(R.string.settings_model_title), onBack = onBack) {
        when (state) {
            AssistantUiState.Loading -> {
                SectionLabel(stringResource(R.string.assistant_section_model))
                Paragraph(stringResource(R.string.assistant_loading))
            }

            is AssistantUiState.Failed -> {
                SectionLabel(stringResource(R.string.assistant_section_model))
                InfoRow(
                    title = stringResource(R.string.assistant_unavailable_title),
                    subtitle = state.message.ifBlank {
                        stringResource(R.string.assistant_load_failed)
                    },
                )
                ActionButton(
                    label = stringResource(R.string.assistant_retry),
                    onClick = actions.retry,
                    emphasis = ActionEmphasis.Primary,
                )
            }

            is AssistantUiState.Ready -> AssistantReady(state = state, actions = actions)
        }
    }
    val ready = state as? AssistantUiState.Ready
    ready?.stepsDialog?.let { dialog ->
        StepsDialog(dialog = dialog, actions = actions)
    }
}

@Composable
private fun AssistantReady(state: AssistantUiState.Ready, actions: AssistantActions) {
    val settings = state.settings
    val separator = stringResource(R.string.assistant_dot_separator)

    SectionLabel(stringResource(R.string.assistant_section_model))
    val effective = settings.effectiveModel
    val current = when {
        effective == null -> stringResource(R.string.assistant_default_model)
        else -> effective.id + separator + effective.providerID + stringResource(
            if (settings.model != null) {
                R.string.assistant_model_override
            } else {
                R.string.assistant_model_agent
            },
        )
    }
    InfoRow(title = stringResource(R.string.assistant_current_model), subtitle = current)
    if (settings.model != null) {
        ActionButton(
            label = stringResource(R.string.assistant_use_agent_model),
            onClick = actions.useAgentModel,
            emphasis = ActionEmphasis.Secondary,
        )
    }
    Paragraph(stringResource(R.string.assistant_applies_note))

    if (settings.models.isNotEmpty()) {
        SectionLabel(stringResource(R.string.assistant_section_models))
        TextFieldRow(
            label = stringResource(R.string.assistant_search_label),
            value = state.query,
            onValueChange = actions.updateQuery,
            hint = stringResource(R.string.assistant_search_hint),
        )
        ModelList(state = state, actions = actions)
    } else {
        Paragraph(stringResource(R.string.assistant_no_models))
    }

    InstructionsSection(state = state, actions = actions)

    SectionLabel(stringResource(R.string.assistant_section_steps))
    InfoRow(
        title = stringResource(R.string.assistant_steps_title),
        subtitle = settings.steps?.let { pluralStringResource(R.plurals.assistant_steps_value, it, it) }
            ?: stringResource(R.string.assistant_steps_default),
    )
    ActionRow(
        title = stringResource(R.string.assistant_steps_change),
        subtitle = stringResource(R.string.assistant_steps_change_subtitle),
        onClick = actions.openSteps,
        kind = ActionRowKind.Navigation,
    )
    Paragraph(stringResource(R.string.assistant_steps_note))
    if (state.busy) Paragraph(stringResource(R.string.assistant_saving))

    state.notice?.let { notice ->
        InfoRow(
            title = stringResource(R.string.assistant_status_title),
            subtitle = assistantNoticeText(notice),
        )
    }
}

@Composable
private fun ModelList(state: AssistantUiState.Ready, actions: AssistantActions) {
    val settings = state.settings
    val effective = settings.effectiveModel
    val needle = state.query.trim()
    val filtered = settings.models.filter { option ->
        needle.isEmpty() ||
            option.name.contains(needle, ignoreCase = true) ||
            option.id.contains(needle, ignoreCase = true) ||
            option.providerID.contains(needle, ignoreCase = true)
    }
    if (filtered.isEmpty()) {
        Paragraph(stringResource(R.string.assistant_no_match, needle))
        return
    }
    val sorted = filtered.sortedWith(
        compareByDescending<ModelOption> { option ->
            effective != null &&
                option.providerID == effective.providerID &&
                option.id == effective.id
        }
            .thenBy { providerRank(it.providerID) }
            .thenBy { it.name.lowercase() },
    )
    val limit = if (needle.isEmpty()) 120 else 160
    val separator = stringResource(R.string.assistant_dot_separator)
    val currentSuffix = stringResource(R.string.assistant_current_suffix)
    sorted.take(limit).forEach { option ->
        val isCurrent = effective != null &&
            option.providerID == effective.providerID &&
            option.id == effective.id
        val subtitle = providerLabel(option.providerID) + separator + option.id +
            if (isCurrent) currentSuffix else ""
        ActionRow(
            title = option.name,
            subtitle = subtitle,
            onClick = { actions.selectModel(option) },
        )
    }
    if (sorted.size > limit) {
        Paragraph(
            stringResource(R.string.assistant_showing, minOf(limit, sorted.size), sorted.size),
        )
    }
}

@Composable
private fun InstructionsSection(state: AssistantUiState.Ready, actions: AssistantActions) {
    val theme = LocalJudeTheme.current
    SectionLabel(stringResource(R.string.assistant_section_instructions))
    Paragraph(stringResource(R.string.assistant_instructions_note))
    state.instructionsError?.let { error ->
        Text(
            text = instructionsErrorText(error),
            style = theme.type.bodySmall,
            color = theme.colors.danger,
            modifier = Modifier.padding(top = dimensionResource(R.dimen.space_6)),
        )
    }
    val value = state.instructionsDraft ?: state.settings.instructions
    InstructionsField(value = value, onValueChange = actions.setInstructionsDraft)
    Text(
        text = stringResource(
            R.string.assistant_instructions_count,
            value.length,
            ASSISTANT_MAX_INSTRUCTIONS,
        ),
        style = theme.type.meta,
        modifier = Modifier.padding(top = dimensionResource(R.dimen.space_4)),
    )
    ActionButton(
        label = stringResource(R.string.assistant_save_instructions),
        onClick = { actions.saveInstructions(value) },
        emphasis = ActionEmphasis.Primary,
    )
    if (state.settings.instructions.isNotEmpty() || value.isNotEmpty()) {
        ActionButton(
            label = stringResource(R.string.assistant_clear_instructions),
            onClick = actions.clearInstructions,
            emphasis = ActionEmphasis.Danger,
        )
    }
}

@Composable
private fun InstructionsField(value: String, onValueChange: (String) -> Unit) {
    val theme = LocalJudeTheme.current
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = dimensionResource(R.dimen.space_6)),
        textStyle = theme.type.body.copy(color = theme.colors.textPrimary),
        placeholder = {
            Text(
                text = stringResource(R.string.assistant_instructions_hint),
                style = theme.type.body,
                color = theme.colors.textMuted,
            )
        },
        minLines = 4,
        shape = theme.shapes.input,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = theme.colors.textPrimary,
            unfocusedTextColor = theme.colors.textPrimary,
            focusedContainerColor = theme.colors.surfaceHigh,
            unfocusedContainerColor = theme.colors.surfaceHigh,
            focusedBorderColor = theme.colors.accent,
            unfocusedBorderColor = theme.colors.stroke,
            cursorColor = theme.colors.accent,
            focusedPlaceholderColor = theme.colors.textMuted,
            unfocusedPlaceholderColor = theme.colors.textMuted,
        ),
    )
}

@Composable
private fun StepsDialog(dialog: StepsDialog, actions: AssistantActions) {
    JudeDialog(
        title = stringResource(R.string.assistant_steps_dialog_title),
        text = stringResource(R.string.assistant_steps_dialog_message),
        confirmLabel = stringResource(R.string.assistant_save),
        onConfirm = actions.saveSteps,
        onDismiss = actions.dismissSteps,
        dismissLabel = stringResource(R.string.assistant_cancel),
        content = {
            TextFieldRow(
                label = stringResource(R.string.assistant_steps_title),
                value = dialog.input,
                onValueChange = actions.updateStepsInput,
                hint = stringResource(R.string.assistant_steps_dialog_hint),
                keyboardType = KeyboardType.Number,
            )
            if (dialog.invalid) {
                ErrorLine(stringResource(R.string.assistant_steps_dialog_error))
            }
            dialog.error?.let { message ->
                ErrorLine(
                    message.takeIf { it.isNotBlank() }
                        ?: stringResource(R.string.assistant_notice_steps_failed),
                )
            }
        },
    )
}

@Composable
private fun ErrorLine(text: String) {
    val theme = LocalJudeTheme.current
    Text(
        text = text,
        style = theme.type.bodySmall,
        color = theme.colors.danger,
        modifier = Modifier.padding(top = dimensionResource(R.dimen.space_4)),
    )
}

@Composable
private fun assistantNoticeText(notice: AssistantNotice): String = when (notice) {
    AssistantNotice.Busy -> stringResource(R.string.assistant_saving)
    AssistantNotice.ModelUpdated -> stringResource(R.string.assistant_notice_model_updated)
    AssistantNotice.UsingAgentModel -> stringResource(R.string.assistant_notice_using_agent)
    is AssistantNotice.ModelFailed -> notice.reason
        ?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.assistant_notice_model_failed)
    AssistantNotice.InstructionsSaved -> stringResource(R.string.assistant_notice_instructions_saved)
    AssistantNotice.InstructionsCleared ->
        stringResource(R.string.assistant_notice_instructions_cleared)
    AssistantNotice.StepsUpdated -> stringResource(R.string.assistant_notice_steps_updated)
}

@Composable
private fun instructionsErrorText(error: AssistantFormError): String = when (error) {
    is AssistantFormError.InstructionsTooLong ->
        pluralStringResource(R.plurals.assistant_instructions_too_long, error.max, error.max)
    is AssistantFormError.Message -> error.text
        ?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.assistant_notice_instructions_failed)
}

@Composable
private fun providerLabel(providerID: String): String = when (providerID) {
    "opencode-go" -> stringResource(R.string.assistant_provider_opencode_go)
    "opencode" -> stringResource(R.string.assistant_provider_opencode)
    "openrouter" -> stringResource(R.string.assistant_provider_openrouter)
    else -> providerID
}

private fun providerRank(providerID: String): Int = when (providerID) {
    "opencode-go" -> 0
    "opencode" -> 1
    "openrouter" -> 2
    else -> 3
}

private val PreviewAssistantSettings = AssistantSettings(
    model = ModelSelection(providerID = "opencode", id = "claude-sonnet-4"),
    effectiveModel = ModelSelection(providerID = "opencode", id = "claude-sonnet-4"),
    steps = 6,
    instructions = "Answer in metric units and keep replies under three sentences.",
    models = listOf(
        ModelOption(providerID = "opencode-go", id = "deepseek-v4", name = "DeepSeek V4"),
        ModelOption(providerID = "opencode", id = "claude-sonnet-4", name = "Claude Sonnet 4"),
        ModelOption(providerID = "openrouter", id = "qwen3-72b", name = "Qwen 3 72B"),
    ),
)

private val PreviewAssistantReady = AssistantUiState.Ready(
    settings = PreviewAssistantSettings,
    notice = AssistantNotice.ModelUpdated,
)

@Preview(showBackground = true)
@Composable
internal fun AssistantScreenPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    AssistantScreen(state = PreviewAssistantReady, onBack = {}, actions = AssistantActions())
}

@Preview(showBackground = true)
@Composable
internal fun AssistantReadyPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    AssistantReady(state = PreviewAssistantReady, actions = AssistantActions())
}

@Preview(showBackground = true)
@Composable
internal fun ModelListPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    ModelList(state = PreviewAssistantReady.copy(query = "claude"), actions = AssistantActions())
}

@Preview(showBackground = true)
@Composable
internal fun InstructionsSectionPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    InstructionsSection(
        state = PreviewAssistantReady.copy(
            instructionsDraft = "Answer in metric units.",
            instructionsError = AssistantFormError.Message("Saving failed"),
        ),
        actions = AssistantActions(),
    )
}

@Preview(showBackground = true)
@Composable
internal fun InstructionsFieldPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    InstructionsField(value = "Answer in metric units.", onValueChange = {})
}

@Preview(showBackground = true)
@Composable
internal fun StepsDialogPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    StepsDialog(
        dialog = StepsDialog(input = "8", invalid = true, error = "Server rejected the value"),
        actions = AssistantActions(),
    )
}

@Preview(showBackground = true)
@Composable
internal fun ErrorLinePreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    ErrorLine("The step limit must be between 1 and 60.")
}
