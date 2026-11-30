package dev.jude.assistant.ui.diagnostics

import dev.jude.assistant.diagnostics.DiagnosticEvent
import dev.jude.assistant.diagnostics.DiagnosticLine
import dev.jude.assistant.diagnostics.HealthProbe
import dev.jude.assistant.backend.McpCatalogRow

/** Everything read from this phone, already worded by the gateway that owns the resources. */
internal data class DiagnosticsSnapshot(
    val serverName: String?,
    val backendUrl: String,
    val device: String?,
    val capabilities: List<DiagnosticLine>,
    val reliability: List<DiagnosticLine>,
    val selfTest: String,
    val events: List<DiagnosticEvent>,
    val toolsEnabled: Int,
    val toolsTotal: Int,
)

internal sealed interface DiagnosticsUiState {

    data object Loading : DiagnosticsUiState

    data class Ready(
        val snapshot: DiagnosticsSnapshot,
        val health: HealthProbe? = null,
        val healthError: String? = null,
        val healthLoading: Boolean = false,
        val model: String? = null,
        val provider: String? = null,
        val steps: Int? = null,
        val settingsError: String? = null,
        val settingsLoading: Boolean = false,
        val catalog: McpCatalogRow? = null,
        val catalogError: String? = null,
        val catalogLoading: Boolean = false,
    ) : DiagnosticsUiState

    data class Failed(val message: String) : DiagnosticsUiState
}
