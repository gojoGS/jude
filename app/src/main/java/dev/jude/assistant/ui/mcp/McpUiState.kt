package dev.jude.assistant.ui.mcp

import dev.jude.assistant.backend.McpServerRow

internal data class McpForm(
    val serverId: String? = null,
    val name: String = "",
    val url: String = "",
    val token: String = "",
    val hadToken: Boolean = false,
    val saving: Boolean = false,
    val error: McpFormError? = null,
)

internal sealed interface McpFormError {
    data object Required : McpFormError
    data class Message(val text: String?) : McpFormError
}

internal sealed interface McpNotice {
    data object Saved : McpNotice
    data object Deleted : McpNotice
    data class ToggleFailed(val reason: String?) : McpNotice
    data class DeleteFailed(val reason: String?) : McpNotice
    data class RestartDone(val message: String) : McpNotice
    data class RestartFailed(val reason: String) : McpNotice
}

internal sealed interface McpUiState {

    data object Loading : McpUiState

    data class Ready(
        val paired: Boolean,
        val servers: List<McpServerRow> = emptyList(),
        val loading: Boolean = false,
        val error: String? = null,
        val form: McpForm? = null,
        val deleting: McpServerRow? = null,
        val notice: McpNotice? = null,
    ) : McpUiState

    data class Failed(val message: String) : McpUiState
}
