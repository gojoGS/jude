package dev.jude.assistant.ui.settings

import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class HistoryUiState(val entries: List<HistoryItem>)

@HiltViewModel
class ActionHistoryViewModel @Inject constructor(
    private val data: ActionHistoryData,
) : ViewModel() {

    private val _state = MutableStateFlow(HistoryUiState(data.entries()))

    val state: StateFlow<HistoryUiState> = _state.asStateFlow()

    fun refresh() {
        _state.value = HistoryUiState(data.entries())
    }

    fun clear() {
        data.clear()
        refresh()
    }
}
