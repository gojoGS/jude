package dev.jude.assistant.ui.assistant

import android.content.Context
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.jude.assistant.backend.AssistantSettings
import dev.jude.assistant.backend.BackendConfig
import dev.jude.assistant.backend.JudeBackend
import dev.jude.assistant.backend.ModelSelection
import javax.inject.Inject
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

internal interface AssistantGateway {

    suspend fun load(): Result<AssistantSettings>

    suspend fun setModel(model: ModelSelection?): Result<AssistantSettings>

    suspend fun setSteps(steps: Int): Result<AssistantSettings>

    suspend fun setInstructions(text: String): Result<AssistantSettings>
}

internal class AssistantGatewayImpl @Inject constructor(
    @ApplicationContext private val context: Context,
) : AssistantGateway {

    override suspend fun load(): Result<AssistantSettings> =
        bridge { callback -> assistantSettings(callback) }

    override suspend fun setModel(model: ModelSelection?): Result<AssistantSettings> =
        bridge { callback -> setAssistantModel(model, callback) }

    override suspend fun setSteps(steps: Int): Result<AssistantSettings> =
        bridge { callback -> setAssistantSteps(steps, callback) }

    override suspend fun setInstructions(text: String): Result<AssistantSettings> =
        bridge { callback -> setAssistantInstructions(text, callback) }

    private suspend fun bridge(
        call: JudeBackend.(callback: (Result<AssistantSettings>) -> Unit) -> Unit,
    ): Result<AssistantSettings> {
        val backend = JudeBackend(BackendConfig(context).connection)
        return suspendCancellableCoroutine { continuation ->
            backend.call { result ->
                if (continuation.isActive) continuation.resume(result)
            }
        }
    }
}

@Module
@InstallIn(SingletonComponent::class)
internal abstract class AssistantModule {

    @Binds
    abstract fun assistantGateway(impl: AssistantGatewayImpl): AssistantGateway
}
