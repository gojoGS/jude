package dev.jude.assistant.ui.assistant

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.jude.assistant.backend.ModelOption
import dev.jude.assistant.backend.ModelSelection
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

@HiltViewModel
internal class AssistantViewModel @Inject constructor(
    private val gateway: AssistantGateway,
) : ViewModel() {

    private val _state = MutableStateFlow<AssistantUiState>(AssistantUiState.Loading)
    val state: StateFlow<AssistantUiState> = _state.asStateFlow()

    private var loadJob: Job? = null
    private var query = ""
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

    fun updateQuery(value: String) {
        query = value
        updateReady { it.copy(query = value) }
    }

    fun setInstructionsDraft(value: String) {
        updateReady { it.copy(instructionsDraft = value) }
    }

    fun selectModel(option: ModelOption) {
        val ready = _state.value as? AssistantUiState.Ready ?: return
        if (ready.busy) {
            updateReady { it.copy(notice = AssistantNotice.Busy) }
            return
        }
        val effective = ready.settings.effectiveModel
        if (effective != null && effective.providerID == option.providerID && effective.id == option.id) {
            return
        }
        saveModel(ModelSelection(option.providerID, option.id))
    }

    fun useAgentModel() {
        saveModel(null)
    }

    fun saveInstructions(text: String) {
        val ready = _state.value as? AssistantUiState.Ready ?: return
        if (ready.busy) return
        if (text.length > ASSISTANT_MAX_INSTRUCTIONS) {
            updateReady {
                it.copy(
                    instructionsDraft = text,
                    instructionsError = AssistantFormError.InstructionsTooLong(
                        ASSISTANT_MAX_INSTRUCTIONS,
                    ),
                )
            }
            return
        }
        _state.value = ready.copy(busy = true, instructionsDraft = text, instructionsError = null)
        viewModelScope.launch {
            gateway.setInstructions(text).fold(
                onSuccess = { settings ->
                    updateReady {
                        it.copy(
                            settings = settings,
                            busy = false,
                            instructionsDraft = null,
                            instructionsError = null,
                            notice = if (text.isEmpty()) {
                                AssistantNotice.InstructionsCleared
                            } else {
                                AssistantNotice.InstructionsSaved
                            },
                        )
                    }
                },
                onFailure = { failure ->
                    updateReady {
                        it.copy(
                            busy = false,
                            instructionsError = AssistantFormError.Message(failure.message),
                        )
                    }
                },
            )
        }
    }

    fun clearInstructions() {
        saveInstructions("")
    }

    fun openStepsDialog() {
        val ready = _state.value as? AssistantUiState.Ready ?: return
        updateReady {
            it.copy(stepsDialog = StepsDialog(input = ready.settings.steps?.toString().orEmpty()))
        }
    }

    fun dismissStepsDialog() {
        updateReady { it.copy(stepsDialog = null) }
    }

    fun updateStepsInput(value: String) {
        updateReady { ready ->
            val dialog = ready.stepsDialog ?: return@updateReady ready
            ready.copy(stepsDialog = dialog.copy(input = value, invalid = false, error = null))
        }
    }

    fun saveSteps() {
        val ready = _state.value as? AssistantUiState.Ready ?: return
        val dialog = ready.stepsDialog ?: return
        if (ready.busy) return
        val value = dialog.input.trim().toIntOrNull()
        if (value == null || value !in MIN_STEPS..MAX_STEPS) {
            updateReady { it.copy(stepsDialog = dialog.copy(invalid = true, error = null)) }
            return
        }
        _state.value = ready.copy(busy = true)
        viewModelScope.launch {
            gateway.setSteps(value).fold(
                onSuccess = { settings ->
                    updateReady {
                        it.copy(
                            settings = settings,
                            busy = false,
                            stepsDialog = null,
                            notice = AssistantNotice.StepsUpdated,
                        )
                    }
                },
                onFailure = { failure ->
                    updateReady {
                        it.copy(
                            busy = false,
                            stepsDialog = dialog.copy(error = failure.message),
                        )
                    }
                },
            )
        }
    }

    private fun saveModel(selection: ModelSelection?) {
        val ready = _state.value as? AssistantUiState.Ready ?: return
        if (ready.busy) return
        _state.value = ready.copy(busy = true, notice = null)
        viewModelScope.launch {
            gateway.setModel(selection).fold(
                onSuccess = { settings ->
                    updateReady {
                        it.copy(
                            settings = settings,
                            busy = false,
                            notice = if (selection == null) {
                                AssistantNotice.UsingAgentModel
                            } else {
                                AssistantNotice.ModelUpdated
                            },
                        )
                    }
                },
                onFailure = { failure ->
                    updateReady {
                        it.copy(busy = false, notice = AssistantNotice.ModelFailed(failure.message))
                    }
                },
            )
        }
    }

    private fun load() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _state.value = AssistantUiState.Loading
            gateway.load().fold(
                onSuccess = { settings ->
                    _state.value = AssistantUiState.Ready(settings = settings, query = query)
                },
                onFailure = { failure ->
                    _state.value = AssistantUiState.Failed(failure.message ?: "")
                },
            )
        }
    }

    private fun updateReady(block: (AssistantUiState.Ready) -> AssistantUiState.Ready) {
        val ready = _state.value as? AssistantUiState.Ready ?: return
        _state.value = block(ready)
    }

    private companion object {
        const val MIN_STEPS = 1
        const val MAX_STEPS = 50
    }
}
