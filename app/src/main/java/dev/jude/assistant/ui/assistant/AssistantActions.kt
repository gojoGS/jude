package dev.jude.assistant.ui.assistant

import dev.jude.assistant.backend.ModelOption

/** Callbacks grouped so the screen takes one parameter instead of a dozen. */
internal data class AssistantActions(
    val retry: () -> Unit = {},
    val updateQuery: (String) -> Unit = {},
    val selectModel: (ModelOption) -> Unit = {},
    val useAgentModel: () -> Unit = {},
    val setInstructionsDraft: (String) -> Unit = {},
    val saveInstructions: (String) -> Unit = {},
    val clearInstructions: () -> Unit = {},
    val openSteps: () -> Unit = {},
    val dismissSteps: () -> Unit = {},
    val updateStepsInput: (String) -> Unit = {},
    val saveSteps: () -> Unit = {},
)
