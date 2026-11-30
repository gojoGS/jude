package dev.jude.assistant.ui.conversations

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.jude.assistant.backend.BackendConfig
import dev.jude.assistant.backend.KnowledgeApi
import dev.jude.assistant.backend.KnowledgeSnapshot
import javax.inject.Inject
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * The Knowledge reads and writes the tab performs, as suspending calls.
 *
 * [dev.jude.assistant.backend.KnowledgeApi] reports through callbacks on OkHttp threads; this gateway
 * bridges each one into a coroutine so the ViewModel never sees a callback.
 */
internal interface KnowledgeGateway {

    fun isConfigured(): Boolean

    suspend fun load(): Result<KnowledgeSnapshot>

    suspend fun acceptSuggestion(id: Long, value: String?): Result<Unit>

    suspend fun dismissSuggestion(id: Long): Result<Unit>

    suspend fun updateMemory(key: String, value: String): Result<Unit>

    suspend fun deleteMemory(key: String): Result<Unit>

    suspend fun saveNote(title: String, body: String): Result<Unit>

    suspend fun deleteNote(title: String): Result<Unit>

    suspend fun addListItem(list: String, text: String): Result<Unit>

    suspend fun setItemDone(list: String, id: Long, done: Boolean): Result<Unit>

    suspend fun deleteItem(list: String, id: Long): Result<Unit>
}

internal class KnowledgeGatewayImpl @Inject constructor(
    @ApplicationContext private val context: Context,
) : KnowledgeGateway {

    private var cachedApi: KnowledgeApi? = null
    private var cachedGeneration = -1

    override fun isConfigured(): Boolean = BackendConfig(context).isConfigured

    override suspend fun load(): Result<KnowledgeSnapshot> = bridge { api().load(it) }

    override suspend fun acceptSuggestion(id: Long, value: String?): Result<Unit> =
        bridge { api().acceptSuggestion(id, value, it) }

    override suspend fun dismissSuggestion(id: Long): Result<Unit> =
        bridge { api().dismissSuggestion(id, it) }

    override suspend fun updateMemory(key: String, value: String): Result<Unit> =
        bridge { api().updateMemory(key, value, it) }

    override suspend fun deleteMemory(key: String): Result<Unit> =
        bridge { api().deleteMemory(key, it) }

    override suspend fun saveNote(title: String, body: String): Result<Unit> =
        bridge { api().saveNote(title, body, it) }

    override suspend fun deleteNote(title: String): Result<Unit> =
        bridge { api().deleteNote(title, it) }

    override suspend fun addListItem(list: String, text: String): Result<Unit> =
        bridge { api().addListItem(list, text, it) }

    override suspend fun setItemDone(list: String, id: Long, done: Boolean): Result<Unit> =
        bridge { api().setItemDone(list, id, done, it) }

    override suspend fun deleteItem(list: String, id: Long): Result<Unit> =
        bridge { api().deleteItem(list, id, it) }

    /** A new pairing means a new token, so the API is rebuilt when the config generation moves. */
    @Synchronized
    private fun api(): KnowledgeApi {
        val config = BackendConfig(context)
        val generation = config.generation
        val current = cachedApi
        if (current != null && generation == cachedGeneration) return current
        cachedGeneration = generation
        return KnowledgeApi(config.connection).also { cachedApi = it }
    }

    private suspend fun <T> bridge(
        call: (callback: (Result<T>) -> Unit) -> Unit,
    ): Result<T> = suspendCancellableCoroutine { continuation ->
        call { result ->
            if (continuation.isActive) continuation.resume(result)
        }
    }
}
