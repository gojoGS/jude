package dev.jude.assistant.ui.diagnostics

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

@HiltViewModel
internal class DiagnosticsViewModel @Inject constructor(
    private val gateway: DiagnosticsGateway,
) : ViewModel() {

    private val _state = MutableStateFlow<DiagnosticsUiState>(DiagnosticsUiState.Loading)
    val state: StateFlow<DiagnosticsUiState> = _state.asStateFlow()

    private var loadJob: Job? = null
    private var skipFirstResume = true

    init {
        load()
    }

    fun retry() {
        load()
    }

    /** Reload when the screen is resumed again, but never alongside the initial load. */
    fun onResume() {
        if (skipFirstResume) {
            skipFirstResume = false
            return
        }
        if (loadJob?.isActive == true) return
        load()
    }

    private fun load() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _state.value = DiagnosticsUiState.Loading
            val snapshot = runCatching { gateway.snapshot() }.getOrElse { failure ->
                _state.value = DiagnosticsUiState.Failed(failure.message ?: "")
                return@launch
            }
            _state.value = DiagnosticsUiState.Ready(
                snapshot = snapshot,
                healthLoading = true,
                settingsLoading = true,
                catalogLoading = true,
            )
            launch { loadHealth() }
            launch { loadSettings() }
            launch { loadCatalog() }
        }
    }

    private suspend fun loadHealth() {
        gateway.health().fold(
            onSuccess = { probe ->
                updateReady { it.copy(health = probe, healthError = null, healthLoading = false) }
            },
            onFailure = { failure ->
                updateReady {
                    it.copy(health = null, healthError = failure.message, healthLoading = false)
                }
            },
        )
    }

    private suspend fun loadSettings() {
        gateway.settings().fold(
            onSuccess = { settings ->
                val model = settings.effectiveModel ?: settings.model
                updateReady {
                    it.copy(
                        model = model?.id,
                        provider = model?.providerID,
                        steps = settings.steps,
                        settingsError = null,
                        settingsLoading = false,
                    )
                }
            },
            onFailure = { failure ->
                updateReady {
                    it.copy(settingsError = failure.message, settingsLoading = false)
                }
            },
        )
    }

    private suspend fun loadCatalog() {
        gateway.mcpCatalog().fold(
            onSuccess = { catalog ->
                updateReady { it.copy(catalog = catalog, catalogError = null, catalogLoading = false) }
            },
            onFailure = { failure ->
                updateReady {
                    it.copy(catalog = null, catalogError = failure.message, catalogLoading = false)
                }
            },
        )
    }

    private fun updateReady(block: (DiagnosticsUiState.Ready) -> DiagnosticsUiState.Ready) {
        val ready = _state.value as? DiagnosticsUiState.Ready ?: return
        _state.value = block(ready)
    }
}
