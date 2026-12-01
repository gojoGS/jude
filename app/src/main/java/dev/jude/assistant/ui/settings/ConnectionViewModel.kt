package dev.jude.assistant.ui.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.jude.assistant.actions.ActionSettings
import dev.jude.assistant.backend.BackendPairingState
import dev.jude.assistant.backend.PairingLogic
import dev.jude.assistant.data.SettingsRepository
import dev.jude.assistant.devices.DeviceBridgePolicy
import dev.jude.assistant.devices.DeviceBridgeService
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PairingInfo(
    val serverName: String,
    val deviceName: String,
    val baseUrl: String,
    val tlsFingerprint: String?,
    val deviceId: String,
)

sealed interface ConnectionNotice {
    data object Pairing : ConnectionNotice
    data class Paired(val serverName: String) : ConnectionNotice
    data object StoreFailed : ConnectionNotice
    data object TestOk : ConnectionNotice
    data class TestFailed(val text: String) : ConnectionNotice
    data class CertificateChanged(val baseUrl: String) : ConnectionNotice
    data object CertificateTrusted : ConnectionNotice
    data object Unpaired : ConnectionNotice
    data object Rotated : ConnectionNotice
    data object RotateStoreFailed : ConnectionNotice
    data class RotateFailed(val text: String) : ConnectionNotice
    data class PairFailed(val text: String) : ConnectionNotice
}

data class ConnectionUiState(
    val pairing: PairingInfo?,
    val busy: Boolean,
    val notice: ConnectionNotice?,
)

@HiltViewModel
class ConnectionViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: SettingsRepository,
    private val api: ConnectionApi,
) : ViewModel() {

    private val refreshSignal = MutableStateFlow(0)
    private val notice = MutableStateFlow<ConnectionNotice?>(null)
    private val busy = MutableStateFlow(false)

    private val pairingFlow = combine(repository.observeConnection(), refreshSignal) { _, _ ->
        repository.pairing()?.toInfo()
    }

    val state: StateFlow<ConnectionUiState> = combine(pairingFlow, notice, busy) { pairing, current, working ->
        ConnectionUiState(pairing = pairing, busy = working, notice = current)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ConnectionUiState(
            pairing = repository.pairing()?.toInfo(),
            busy = false,
            notice = null,
        ),
    )

    fun refresh() {
        refreshSignal.update { it + 1 }
    }

    fun pair(host: String, code: String, deviceName: String) {
        busy.value = true
        notice.value = ConnectionNotice.Pairing
        api.pair(host, code, deviceName) { result ->
            result.onSuccess { saved ->
                viewModelScope.launch {
                    // A pairing is a new connection, so a stop recorded from the old
                    // notification no longer applies; without this, re-pairing would leave the
                    // bridge down until the user found a switch.
                    ActionSettings.setBridgeStopped(context, false)
                    notice.value = if (repository.savePairing(saved)) {
                        refreshNow()
                        // The app is already in the foreground, so no resume will start it.
                        if (DeviceBridgePolicy.canRun(context)) DeviceBridgeService.start(context)
                        ConnectionNotice.Paired(saved.serverName)
                    } else {
                        ConnectionNotice.StoreFailed
                    }
                    busy.value = false
                }
            }.onFailure { error ->
                viewModelScope.launch {
                    notice.value = ConnectionNotice.PairFailed(PairingLogic.pairFailureMessage(error))
                    busy.value = false
                }
            }
        }
    }

    fun test() {
        val pairing = repository.pairing() ?: return
        notice.value = null
        api.test(pairing.connection()) { result ->
            notice.value = result.fold(
                onSuccess = { ConnectionNotice.TestOk },
                onFailure = { error ->
                    if (PairingLogic.isCertificateFailure(error)) {
                        ConnectionNotice.CertificateChanged(pairing.baseUrl)
                    } else {
                        ConnectionNotice.TestFailed(PairingLogic.describeTransportError(error))
                    }
                },
            )
        }
    }

    fun rotate() {
        val pairing = repository.pairing() ?: return
        busy.value = true
        api.rotate(pairing) { result ->
            result.onSuccess { updated ->
                viewModelScope.launch {
                    notice.value = if (repository.savePairing(updated)) {
                        refreshNow()
                        ConnectionNotice.Rotated
                    } else {
                        ConnectionNotice.RotateStoreFailed
                    }
                    busy.value = false
                }
            }.onFailure { error ->
                viewModelScope.launch {
                    notice.value = ConnectionNotice.RotateFailed(
                        PairingLogic.describeTransportError(error),
                    )
                    busy.value = false
                }
            }
        }
    }

    fun unpair() {
        DeviceBridgeService.stop(context)
        // The stop belonged to the pairing that is being dropped; leaving it behind would keep the
        // bridge down after the next pairing.
        ActionSettings.setBridgeStopped(context, false)
        viewModelScope.launch {
            repository.clearConnection()
            refreshNow()
            notice.value = ConnectionNotice.Unpaired
        }
    }

    fun trustCertificate() {
        val pairing = repository.pairing() ?: return
        api.fetchFingerprint(pairing.baseUrl) { result ->
            result.onSuccess { fingerprint ->
                val updated = BackendPairingState(
                    baseUrl = pairing.baseUrl,
                    deviceId = pairing.deviceId,
                    token = pairing.token,
                    tlsFingerprint = fingerprint,
                    serverName = pairing.serverName,
                    deviceName = pairing.deviceName,
                )
                viewModelScope.launch {
                    notice.value = if (repository.savePairing(updated)) {
                        refreshNow()
                        ConnectionNotice.CertificateTrusted
                    } else {
                        ConnectionNotice.StoreFailed
                    }
                }
            }.onFailure { error ->
                notice.value = ConnectionNotice.TestFailed(
                    PairingLogic.describeTransportError(error),
                )
            }
        }
    }

    fun dismissNotice() {
        notice.value = null
    }

    private fun refreshNow() {
        refreshSignal.update { it + 1 }
    }

    private fun BackendPairingState.toInfo(): PairingInfo = PairingInfo(
        serverName = serverName,
        deviceName = deviceName,
        baseUrl = baseUrl,
        tlsFingerprint = tlsFingerprint,
        deviceId = deviceId,
    )
}
