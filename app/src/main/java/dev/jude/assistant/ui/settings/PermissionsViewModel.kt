package dev.jude.assistant.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.jude.assistant.data.SettingsRepository
import dev.jude.assistant.devices.BridgeState
import dev.jude.assistant.devices.DeviceBridgeService
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PermissionsUiState(
    val actionsEnabled: Boolean,
    val backgroundEnabled: Boolean,
    val bridgeStopped: Boolean,
    val bridge: BridgeState,
    val access: AccessState,
    val tools: List<ToolAccess>,
    val blockedCount: Int,
)

@HiltViewModel
class PermissionsViewModel @Inject constructor(
    private val repository: SettingsRepository,
    private val data: ActionPermissionStore,
) : ViewModel() {

    private val refreshSignal = MutableStateFlow(0)

    val state: StateFlow<PermissionsUiState> = combine(
        repository.observeActionsEnabled(),
        repository.observeBackgroundEnabled(),
        refreshSignal,
        DeviceBridgeService.state,
    ) { actions, background, _, bridge ->
        PermissionsUiState(
            actionsEnabled = actions,
            backgroundEnabled = background,
            // Read, not observed: the notification writes the stop and stops the service in one
            // go, so the state change above re-reads it, and the screen's own writes refresh().
            bridgeStopped = data.bridgeStopped(),
            bridge = bridge,
            access = data.access(),
            tools = data.tools(),
            blockedCount = data.blockedCount(),
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = PermissionsUiState(
            actionsEnabled = repository.actionsEnabled(),
            backgroundEnabled = repository.backgroundEnabled(),
            bridgeStopped = data.bridgeStopped(),
            bridge = DeviceBridgeService.state.value,
            access = data.access(),
            tools = data.tools(),
            blockedCount = data.blockedCount(),
        ),
    )

    fun refresh() {
        refreshSignal.update { it + 1 }
    }

    fun setActionsEnabled(enabled: Boolean) {
        viewModelScope.launch { repository.setActionsEnabled(enabled) }
    }

    fun setBackgroundEnabled(enabled: Boolean) {
        viewModelScope.launch { repository.setBackgroundEnabled(enabled) }
    }

    /** A start from this screen is the consent that ends the user's stop from the notification. */
    fun setBridgeStopped(stopped: Boolean) {
        data.setBridgeStopped(stopped)
        refresh()
    }

    fun setToolEnabled(id: String, enabled: Boolean) {
        data.setToolEnabled(id, enabled)
        refresh()
    }

    fun setBlockedPackages(packages: Set<String>) {
        data.setBlockedPackages(packages)
        refresh()
    }

    fun blockedPackages(): Set<String> = data.blockedPackages()
}
