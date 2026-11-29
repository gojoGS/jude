package dev.jude.assistant

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody


/**
 * Backend transcript sync. The phone stays usable offline: writes are debounced per conversation
 * and pushed in the background, while pulls merge newer remote snapshots into [ConversationStore].
 *
 * Last-writer-wins by the conversation `updatedAt` the phone already maintains. The backend keeps
 * the canonical copy and never drops its OpenCode session mapping when a snapshot arrives.
 */
object ConversationSync {

    private const val PUSH_DEBOUNCE_MS = 600L

    /** Read per call: the endpoint can change in Settings while this process stays alive. */
    private fun configuredConnection(context: Context): BackendConnection? =
        BackendConfig(context).connection.takeIf { it.isConfigured }

    private var cachedClient: OkHttpClient? = null
    private var cachedClientKey: String? = null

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

    private val mainHandler = Handler(Looper.getMainLooper())

    /** Network work is serialized so a delete cannot overtake a pending push for the same id. */
    private val io = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "conversation-sync").apply { isDaemon = true }
    }

    /** One debounce slot per conversation id; the last write wins. */
    private val pendingPushes = ConcurrentHashMap<String, Runnable>()

    /**
     * A pull merges remote snapshots; the store itself never pushes, but a caller may wrap a batch
     * of local writes so they are not echoed back to the backend.
     */
    @Volatile
    private var suppressPushes = false

    internal fun suppress(block: () -> Unit) {
        suppressPushes = true
        try {
            block()
        } finally {
            suppressPushes = false
        }
    }

    /**
     * Schedules a debounced snapshot push. Callers invoke this after a local store mutation; the
     * store itself has no network dependency, and a pull only writes local data.
     */
    fun push(context: Context, conversation: Conversation) {
        if (suppressPushes) return
        // A conversation with no messages carries nothing the backend needs, and pushing one
        // leaves a stub there after the phone drops it again.
        if (conversation.messages.isEmpty()) return
        // A turn still waiting, failed, or cancelled is local state until it actually goes through.
        if (conversation.messages.none { it.delivery == null }) return
        if (configuredConnection(context) == null) return
        val appContext = context.applicationContext
        val id = conversation.id
        pendingPushes.remove(id)?.let { mainHandler.removeCallbacks(it) }
        val task = Runnable {
            pendingPushes.remove(id)
            // Read at send time so a burst of writes is coalesced into the newest transcript.
            val latest = ConversationStore.snapshot(appContext, id) ?: return@Runnable
            io.execute {
                val connection = configuredConnection(appContext) ?: return@execute
                putConversation(connection, latest)
            }
        }
        pendingPushes[id] = task
        mainHandler.postDelayed(task, PUSH_DEBOUNCE_MS)
    }

    /** Removes the transcript (and its OpenCode session) on the backend. Idempotent there. */
    fun delete(context: Context, conversationId: String) {
        val appContext = context.applicationContext
        pendingPushes.remove(conversationId)?.let { mainHandler.removeCallbacks(it) }
        io.execute {
            val connection = configuredConnection(appContext) ?: return@execute
            deleteConversation(connection, conversationId)
        }
    }

    /**
     * Pulls every conversation the backend knows and merges newer snapshots into the local store.
     * [onComplete] runs on the UI thread with true when the local store changed.
     */
    fun pullAll(context: Context, onComplete: (Boolean) -> Unit) {
        val appContext = context.applicationContext
        io.execute {
            val connection = configuredConnection(appContext)
            val changed = connection != null && pull(appContext, connection)
            mainHandler.post { onComplete(changed) }
        }
    }

    // ------------------------------------------------------------------ http

    private fun conversationsUrl(connection: BackendConnection) =
        connection.url.toHttpUrlOrNull()?.newBuilder()?.addPathSegment("conversations")?.build()

    private fun conversationUrl(connection: BackendConnection, id: String) =
        conversationsUrl(connection)?.newBuilder()?.addPathSegment(id)?.build()

    private fun authorized(connection: BackendConnection, request: Request.Builder): Request.Builder =
        request.header("Authorization", "Bearer ${connection.token}")

    private fun putConversation(connection: BackendConnection, conversation: Conversation) {
        val url = conversationUrl(connection, conversation.id) ?: return
        // A queued, failed, or cancelled turn is local state until it actually goes through.
        val body = ConversationCodec.encode(conversation, includeQueued = false).toRequestBody(JSON)
        val request = authorized(connection, Request.Builder().url(url)).put(body).build()
        try {
            http(connection).newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val text = runCatching { response.body?.string().orEmpty() }.getOrDefault("")
                    EventLog.add("Conversation push failed: HTTP ${response.code} ${text.take(120)}")
                }
            }
        } catch (e: Exception) {
            EventLog.add("Conversation push failed: ${e.message}")
        }
    }

    private fun deleteConversation(connection: BackendConnection, conversationId: String) {
        val url = conversationUrl(connection, conversationId) ?: return
        val request = authorized(connection, Request.Builder().url(url)).delete().build()
        try {
            http(connection).newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    EventLog.add("Conversation delete failed: HTTP ${response.code}")
                }
            }
        } catch (e: Exception) {
            EventLog.add("Conversation delete failed: ${e.message}")
        }
    }

    private fun pull(context: Context, connection: BackendConnection): Boolean {
        val url = conversationsUrl(connection) ?: return false
        val request = authorized(connection, Request.Builder().url(url)).get().build()
        return try {
            http(connection).newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    EventLog.add("Conversation pull failed: HTTP ${response.code}")
                    return false
                }
                val raw = runCatching { response.body?.string().orEmpty() }.getOrDefault("")
                val remote = ConversationStore.parseRemote(raw)
                if (remote.isEmpty()) false else ConversationStore.mergeRemote(context, remote)
            }
        } catch (e: Exception) {
            EventLog.add("Conversation pull failed: ${e.message}")
            false
        }
    }

    private val JSON = "application/json".toMediaType()
}
