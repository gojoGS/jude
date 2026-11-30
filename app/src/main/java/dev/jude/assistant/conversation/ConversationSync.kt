package dev.jude.assistant.conversation

import dev.jude.assistant.backend.BackendConnection
import dev.jude.assistant.backend.BackendHttp
import dev.jude.assistant.data.ConversationMerger
import dev.jude.assistant.data.SettingsRepository
import dev.jude.assistant.data.db.ConversationDao
import dev.jude.assistant.diagnostics.EventLog
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Backend transcript sync. The phone stays usable offline: a local write schedules a debounced
 * per-conversation push, and a pull merges newer remote snapshots into Room.
 *
 * Each conversation has its own debounce slot, so two threads written in the same burst both
 * reach the backend while a burst on one thread coalesces to the newest transcript. Pushes run on
 * one coroutine dispatcher, which keeps a delete from overtaking a pending push for the same id.
 */
@Singleton
class ConversationSync @Inject constructor(
    private val settings: SettingsRepository,
    private val dao: ConversationDao,
    private val merger: ConversationMerger,
) : dev.jude.assistant.data.ConversationPusher {

    /**
     * Pushes and deletes run one at a time: a delete cannot overtake an in-flight push for the
     * same transcript, and a blocking HTTP call holds the slot until it returns.
     */
    private val dispatcher = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    /** One debounce job per conversation id; the last write wins. */
    private val pending = ConcurrentHashMap<String, Job>()

    private var cachedClient: OkHttpClient? = null
    private var cachedClientKey: String? = null

    /** Schedules a debounced snapshot push; nothing is sent for a conversation that is empty. */
    override fun enqueue(conversation: Conversation) {
        // A conversation with no messages carries nothing the backend needs, and pushing one
        // leaves a stub there after the phone drops it again.
        if (conversation.messages.isEmpty()) return
        // A turn still waiting, failed, or cancelled is local state until it actually goes through.
        if (conversation.messages.none { it.delivery == null }) return
        val id = conversation.id
        pending.remove(id)?.cancel()
        val job = scope.launch {
            delay(PUSH_DEBOUNCE_MS)
            val connection = settings.connection().takeIf { it.isConfigured } ?: return@launch
            // Read at send time so a burst of writes is coalesced into the newest transcript.
            val latest = dao.load(id)?.toModel() ?: return@launch
            put(connection, latest)
        }
        pending[id] = job
        job.invokeOnCompletion { pending.remove(id, job) }
    }

    /** Removes the transcript (and its OpenCode session) on the backend. Idempotent there. */
    override fun delete(conversationId: String) {
        pending.remove(conversationId)?.cancel()
        scope.launch { deleteNow(conversationId) }
    }

    /**
     * Pulls every conversation the backend knows and merges newer snapshots. Returns true when
     * the local store changed. Safe to call from a UI resume: it only reads remote data.
     */
    override suspend fun pullAll(): Boolean = withContext(Dispatchers.IO) {
        val connection = settings.connection().takeIf { it.isConfigured } ?: return@withContext false
        val raw = get(connection) ?: return@withContext false
        val remote = ConversationCodec.decodeRemote(raw)
        if (remote.isEmpty()) false else merger.merge(remote)
    }

    // ------------------------------------------------------------------ http

    private suspend fun put(connection: BackendConnection, conversation: Conversation) {
        val url = conversationUrl(connection, conversation.id) ?: return
        val body = ConversationCodec.encode(conversation, includeQueued = false)
            .toRequestBody(JSON)
        val request = authorized(connection, Request.Builder().url(url)).put(body).build()
        try {
            http(connection).newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val text = runCatching { response.body?.string().orEmpty() }.getOrDefault("")
                    EventLog.add("Conversation push failed: HTTP ${response.code} ${text.take(120)}")
                }
            }
        } catch (expected: Exception) {
            EventLog.add("Conversation push failed: ${expected.message}")
        }
    }

    private fun deleteNow(conversationId: String) {
        val connection = settings.connection().takeIf { it.isConfigured } ?: return
        val url = conversationUrl(connection, conversationId) ?: return
        val request = authorized(connection, Request.Builder().url(url)).delete().build()
        try {
            http(connection).newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    EventLog.add("Conversation delete failed: HTTP ${response.code}")
                }
            }
        } catch (expected: Exception) {
            EventLog.add("Conversation delete failed: ${expected.message}")
        }
    }

    private fun get(connection: BackendConnection): String? {
        val url = conversationsUrl(connection) ?: return null
        val request = authorized(connection, Request.Builder().url(url)).get().build()
        return try {
            http(connection).newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    EventLog.add("Conversation pull failed: HTTP ${response.code}")
                    return null
                }
                runCatching { response.body?.string().orEmpty() }.getOrDefault("")
            }
        } catch (expected: Exception) {
            EventLog.add("Conversation pull failed: ${expected.message}")
            null
        }
    }

    private fun conversationsUrl(connection: BackendConnection) =
        connection.url.toHttpUrlOrNull()?.newBuilder()?.addPathSegment("conversations")?.build()

    private fun conversationUrl(connection: BackendConnection, id: String) =
        conversationsUrl(connection)?.newBuilder()?.addPathSegment(id)?.build()

    private fun authorized(connection: BackendConnection, request: Request.Builder): Request.Builder =
        request.header("Authorization", "Bearer ${connection.token}")

    private fun http(connection: BackendConnection): OkHttpClient {
        val key = connection.url + "|" + connection.tlsFingerprint
        synchronized(this) {
            cachedClient?.let { if (cachedClientKey == key) return it }
            return BackendHttp.client(
                connection,
                connectTimeoutMs = 15_000,
                readTimeoutMs = 30_000,
                writeTimeoutMs = 30_000,
            ).also {
                cachedClient = it
                cachedClientKey = key
            }
        }
    }

    private companion object {
        const val PUSH_DEBOUNCE_MS = 600L
        val JSON = "application/json".toMediaType()
    }
}
