package dev.jude.assistant.ui.assistant

import dev.jude.assistant.backend.AssistantSettings

internal const val ASSISTANT_MAX_INSTRUCTIONS = 2_000

internal data class StepsDialog(
    val input: String,
    val invalid: Boolean = false,
    val error: String? = null,
)

internal sealed interface AssistantFormError {
    data class InstructionsTooLong(val max: Int) : AssistantFormError
    data class Message(val text: String?) : AssistantFormError
}

internal sealed interface AssistantNotice {
    data object Busy : AssistantNotice
    data object ModelUpdated : AssistantNotice
    data object UsingAgentModel : AssistantNotice
    data class ModelFailed(val reason: String?) : AssistantNotice
    data object InstructionsSaved : AssistantNotice
    data object InstructionsCleared : AssistantNotice
    data object StepsUpdated : AssistantNotice
}

internal sealed interface AssistantUiState {

    data object Loading : AssistantUiState

    data class Ready(
        val settings: AssistantSettings,
        val query: String = "",
        val busy: Boolean = false,
        val instructionsDraft: String? = null,
        val instructionsError: AssistantFormError? = null,
        val stepsDialog: StepsDialog? = null,
        val notice: AssistantNotice? = null,
    ) : AssistantUiState

    data class Failed(val message: String) : AssistantUiState
}
