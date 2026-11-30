package dev.jude.assistant.ui.mcp

import android.content.Context
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.jude.assistant.R
import dev.jude.assistant.backend.BackendConfig
import dev.jude.assistant.backend.BackendConnection
import dev.jude.assistant.backend.McpServerRow
import dev.jude.assistant.backend.McpServersApi
import javax.inject.Inject
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

internal interface McpGateway {

    fun isPaired(): Boolean

    suspend fun list(): Result<List<McpServerRow>>

    suspend fun add(name: String, url: String, token: String?): Result<McpServerRow>

    suspend fun update(
        id: String,
        name: String? = null,
        url: String? = null,
        token: String? = null,
        enabled: Boolean? = null,
    ): Result<McpServerRow>

    suspend fun delete(id: String): Result<Unit>

    suspend fun restart(): Result<String>
}

internal class McpGatewayImpl @Inject constructor(
    @ApplicationContext private val context: Context,
) : McpGateway {

    override fun isPaired(): Boolean = BackendConfig(context).pairing != null

    override suspend fun list(): Result<List<McpServerRow>> = bridge { callback ->
        val connection = connection()
        if (connection == null) {
            callback(absent())
        } else {
            McpServersApi.list(connection, callback)
        }
    }

    override suspend fun add(name: String, url: String, token: String?): Result<McpServerRow> =
        bridge { callback ->
            val connection = connection()
            if (connection == null) {
                callback(absent())
            } else {
                McpServersApi.add(connection, name, url, token, callback)
            }
        }

    override suspend fun update(
        id: String,
        name: String?,
        url: String?,
        token: String?,
        enabled: Boolean?,
    ): Result<McpServerRow> = bridge { callback ->
        val connection = connection()
        if (connection == null) {
            callback(absent())
        } else {
            McpServersApi.update(
                connection = connection,
                id = id,
                name = name,
                url = url,
                token = token,
                enabled = enabled,
                callback = callback,
            )
        }
    }

    override suspend fun delete(id: String): Result<Unit> = bridge { callback ->
        val connection = connection()
        if (connection == null) {
            callback(absent())
        } else {
            McpServersApi.delete(connection, id, callback)
        }
    }

    override suspend fun restart(): Result<String> = bridge { callback ->
        val connection = connection()
        if (connection == null) {
            callback(absent())
        } else {
            McpServersApi.restart(connection, callback)
        }
    }

    private fun connection(): BackendConnection? = BackendConfig(context).pairing?.connection()

    private fun <T> absent(): Result<T> =
        Result.failure(IllegalStateException(context.getString(R.string.mcp_not_paired_title)))

    private suspend fun <T> bridge(
        call: (callback: (Result<T>) -> Unit) -> Unit,
    ): Result<T> = suspendCancellableCoroutine { continuation ->
        call { result ->
            if (continuation.isActive) continuation.resume(result)
        }
    }
}

@Module
@InstallIn(SingletonComponent::class)
internal abstract class McpModule {

    @Binds
    abstract fun mcpGateway(impl: McpGatewayImpl): McpGateway
}
