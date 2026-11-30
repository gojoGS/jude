package dev.jude.assistant.ui.devices

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.jude.assistant.devices.DevicesView
import java.time.ZoneId
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

@HiltViewModel
internal class DevicesViewModel @Inject constructor(
    private val gateway: DevicesGateway,
) : ViewModel() {

    private val _state = MutableStateFlow<DevicesUiState>(DevicesUiState.Loading)
    val state: StateFlow<DevicesUiState> = _state.asStateFlow()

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

    fun requestRotate() {
        val ready = _state.value as? DevicesUiState.Ready ?: return
        if (!ready.paired || ready.busy) return
        _state.value = ready.copy(confirmRotate = true, notice = null)
    }

    fun cancelRotate() {
        updateReady { it.copy(confirmRotate = false) }
    }

    fun confirmRotate() {
        val ready = _state.value as? DevicesUiState.Ready ?: return
        if (ready.busy) return
        _state.value = ready.copy(confirmRotate = false, busy = true, notice = null)
        viewModelScope.launch {
            val result = gateway.rotate()
            result.fold(
                onSuccess = { updated ->
                    val stored = runCatching { gateway.savePairing(updated) }.getOrDefault(false)
                    if (stored) {
                        load(DevicesNotice.Rotated)
                    } else {
                        updateReady {
                            it.copy(busy = false, notice = DevicesNotice.RotateStoreFailed)
                        }
                    }
                },
                onFailure = { failure ->
                    updateReady {
                        it.copy(busy = false, notice = DevicesNotice.RotateFailed(failure.message))
                    }
                },
            )
        }
    }

    private fun load(notice: DevicesNotice? = null) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            val pairing = gateway.pairing()
            if (pairing == null) {
                _state.value = DevicesUiState.Ready(paired = false, notice = notice)
                return@launch
            }
            val previous = _state.value as? DevicesUiState.Ready
            _state.value = DevicesUiState.Ready(
                paired = true,
                rows = (previous?.rows).orEmpty(),
                legacy = pairing.legacy,
                loading = true,
                notice = notice,
            )
            val result = runCatching { gateway.list() }
                .getOrElse { Result.failure(it) }
            _state.value = result.fold(
                onSuccess = { devices ->
                    DevicesUiState.Ready(
                        paired = true,
                        rows = DevicesView.rows(
                            devices = devices,
                            currentDeviceId = pairing.deviceId,
                            now = System.currentTimeMillis(),
                            zone = ZoneId.systemDefault(),
                            locale = Locale.getDefault(),
                        ),
                        legacy = pairing.legacy,
                        notice = notice,
                    )
                },
                onFailure = { failure ->
                    DevicesUiState.Ready(
                        paired = true,
                        legacy = pairing.legacy,
                        error = failure.message ?: "",
                        notice = notice,
                    )
                },
            )
        }
    }

    private fun updateReady(block: (DevicesUiState.Ready) -> DevicesUiState.Ready) {
        val ready = _state.value as? DevicesUiState.Ready ?: return
        _state.value = block(ready)
    }
}
