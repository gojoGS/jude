package dev.jude.assistant.ui.settings

import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class ReliabilityUiState(
    val snapshot: ReliabilitySnapshot,
    val selfTestScheduled: Boolean = false,
    val selfTestScheduleFailed: Boolean = false,
)

@HiltViewModel
class ReliabilityViewModel @Inject constructor(
    private val data: ReliabilityData,
) : ViewModel() {

    private val _state = MutableStateFlow(ReliabilityUiState(data.snapshot()))

    val state: StateFlow<ReliabilityUiState> = _state.asStateFlow()

    fun refresh() {
        _state.update { it.copy(snapshot = data.snapshot()) }
    }

    fun startSelfTest() {
        val scheduled = data.scheduleSelfTest()
        _state.update {
            it.copy(
                snapshot = data.snapshot(),
                selfTestScheduled = scheduled,
                selfTestScheduleFailed = !scheduled,
            )
        }
    }

    fun consumeSelfTestScheduled() {
        _state.update { it.copy(selfTestScheduled = false) }
    }

    fun consumeSelfTestScheduleFailed() {
        _state.update { it.copy(selfTestScheduleFailed = false) }
    }
}
