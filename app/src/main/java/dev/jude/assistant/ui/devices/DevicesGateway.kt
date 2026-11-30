package dev.jude.assistant.ui.devices

import android.content.Context
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.jude.assistant.R
import dev.jude.assistant.backend.BackendConfig
import dev.jude.assistant.backend.BackendPairingState
import dev.jude.assistant.backend.PairingApi
import dev.jude.assistant.backend.PairingLogic
import dev.jude.assistant.devices.DevicesApi
import dev.jude.assistant.devices.DevicesSummaryCache
import dev.jude.assistant.devices.DevicesView
import dev.jude.assistant.devices.PairedDevice
import java.io.IOException
import javax.inject.Inject
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/** The pairing fields the screen needs; the token deliberately stays inside the gateway. */
internal data class DevicesPairing(
    val deviceId: String,
    val legacy: Boolean,
)

/** Everything the screen asks of the laptop, expressed as suspending calls. */
internal interface DevicesGateway {

    fun pairing(): DevicesPairing?

    suspend fun list(): Result<List<PairedDevice>>

    suspend fun rotate(): Result<BackendPairingState>

    fun savePairing(state: BackendPairingState): Boolean
}

internal class DevicesGatewayImpl @Inject constructor(
    @ApplicationContext private val context: Context,
) : DevicesGateway {

    override fun pairing(): DevicesPairing? {
        val state = BackendConfig(context).pairing ?: return null
        val id = state.deviceId
        return DevicesPairing(
            deviceId = id,
            legacy = id.isBlank() || id == DevicesView.LEGACY_ID,
        )
    }

    override suspend fun list(): Result<List<PairedDevice>> {
        val pairing = BackendConfig(context).pairing
            ?: return Result.failure(
                IllegalStateException(context.getString(R.string.devices_not_paired_title)),
            )
        return suspendCancellableCoroutine { continuation ->
            DevicesApi.list(pairing.connection()) { result ->
                if (continuation.isActive) continuation.resume(result)
            }
        }.onSuccess { DevicesSummaryCache.write(context, it) }
    }

    override suspend fun rotate(): Result<BackendPairingState> {
        val pairing = BackendConfig(context).pairing
            ?: return Result.failure(IllegalStateException(context.getString(R.string.devices_not_paired_title)))
        return suspendCancellableCoroutine { continuation ->
            PairingApi.rotate(pairing) { result ->
                val mapped = result.fold(
                    onSuccess = { Result.success(it) },
                    onFailure = {
                        Result.failure(IOException(PairingLogic.describeTransportError(it), it))
                    },
                )
                if (continuation.isActive) continuation.resume(mapped)
            }
        }
    }

    override fun savePairing(state: BackendPairingState): Boolean =
        BackendConfig(context).savePairing(state)
}

@Module
@InstallIn(SingletonComponent::class)
internal abstract class DevicesModule {

    @Binds
    abstract fun devicesGateway(impl: DevicesGatewayImpl): DevicesGateway
}
