package dev.jude.assistant.ui.devices

import dev.jude.assistant.devices.DeviceRowView

/** What the devices screen can show. [Ready.paired] keeps the unpaired instructions in one state. */
internal sealed interface DevicesUiState {

    data object Loading : DevicesUiState

    data class Ready(
        val paired: Boolean,
        val rows: List<DeviceRowView> = emptyList(),
        val legacy: Boolean = false,
        val loading: Boolean = false,
        val error: String? = null,
        val busy: Boolean = false,
        val confirmRotate: Boolean = false,
        val notice: DevicesNotice? = null,
    ) : DevicesUiState

    data class Failed(val message: String) : DevicesUiState
}

/** One-shot results of the rotate action, worded by the screen because it owns the resources. */
internal sealed interface DevicesNotice {
    data object Rotated : DevicesNotice
    data object RotateStoreFailed : DevicesNotice
    data class RotateFailed(val reason: String?) : DevicesNotice
}
