package dev.jude.assistant.ui.settings

import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ScreenAwarenessAccess {
    GRANTED,
    DISCONNECTED,
    MISSING,
}

data class ScreenAwarenessUiState(
    val enabled: Boolean = false,
    val askEveryTime: Boolean = true,
    val access: ScreenAwarenessAccess = ScreenAwarenessAccess.MISSING,
    val blockedCount: Int = 0,
    val permissionPrompt: Boolean = false,
)

@HiltViewModel
class ScreenAwarenessViewModel @Inject constructor(
    private val store: ScreenAwarenessStore,
) : ViewModel() {

    private val mutableState = MutableStateFlow(read())

    val state: StateFlow<ScreenAwarenessUiState> = mutableState.asStateFlow()

    fun refresh() {
        mutableState.value = read()
    }

    fun setEnabled(enabled: Boolean) {
        store.setEnabled(enabled)
        val prompt = enabled && !store.accessibilityGranted()
        mutableState.value = read().copy(permissionPrompt = prompt)
    }

    fun setAskEveryTime(ask: Boolean) {
        store.setAskEveryTime(ask)
        mutableState.value = read()
    }

    fun setBlockedPackages(packages: Set<String>) {
        store.setBlockedPackages(packages)
        mutableState.value = read()
    }

    fun blockedPackages(): Set<String> = store.blockedPackages()

    fun dismissPermissionPrompt() {
        mutableState.value = mutableState.value.copy(permissionPrompt = false)
    }

    private fun read(): ScreenAwarenessUiState = ScreenAwarenessUiState(
        enabled = store.enabled(),
        askEveryTime = store.askEveryTime(),
        access = when {
            !store.accessibilityGranted() -> ScreenAwarenessAccess.MISSING
            store.serviceConnected() -> ScreenAwarenessAccess.GRANTED
            else -> ScreenAwarenessAccess.DISCONNECTED
        },
        blockedCount = store.blockedPackages().size,
    )
}
