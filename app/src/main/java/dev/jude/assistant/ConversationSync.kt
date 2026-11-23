package dev.jude.assistant

import android.content.Context
import android.os.Handler
import android.os.Looper
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Backend transcript sync. The phone stays usable offline: writes are debounced per conversation
 * and pushed in the background, while pulls merge newer remote snapshots into [ConversationStore].
 *
 * Last-writer-wins by the conversation `updatedAt` the phone already maintains. The backend keeps
 * the canonical copy and never drops its OpenCode session mapping when a snapshot arrives.
 */
object ConversationSync {

    private const val PUSH_DEBOUNCE_MS = 600L

    private val baseUrl = BuildConfig.BACKEND_URL.trimEnd('/')
    private val token = BuildConfig.BACKEND_TOKEN
    private val enabled = baseUrl.isNotBlank() && token.isNotBlank()

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private val mainHandler = Handler(Looper.getMainLooper())

    /** Network work is serialized so a delete cannot overtake a pending push for the same id. */
    private val io = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "conversation-sync").apply { isDaemon = true }
    }

    /** One debounce slot per conversation id; the last write wins. */
    private val pendingPushes = ConcurrentHashMap<String, Runnable>()

    /** Set while a pull writes remote data, so those writes are not pushed straight back. */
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

    /** Schedules a debounced snapshot push. The store calls this after every local mutation. */
    fun push(context: Context, conversation: Conversation) {
        if (!enabled || suppressPushes) return
        val appContext = context.applicationContext
        val id = conversation.id
        pendingPushes.remove(id)?.let { mainHandler.removeCallbacks(it) }
        val task = Runnable {
            pendingPushes.remove(id)
            // Read at send time so a burst of writes is coalesced into the newest transcript.
            val latest = ConversationStore.snapshot(appContext, id) ?: return@Runnable
            io.execute { putConversation(latest) }
        }
        pendingPushes[id] = task
        mainHandler.postDelayed(task, PUSH_DEBOUNCE_MS)
    }

    /** Removes the transcript (and its OpenCode session) on the backend. Idempotent there. */
    fun delete(context: Context, conversationId: String) {
        if (!enabled) return
        pendingPushes.remove(conversationId)?.let { mainHandler.removeCallbacks(it) }
        io.execute { deleteConversation(conversationId) }
    }

    /**
     * Pulls every conversation the backend knows and merges newer snapshots into the local store.
     * [onComplete] runs on the UI thread with true when the local store changed.
     */
    fun pullAll(context: Context, onComplete: (Boolean) -> Unit) {
        if (!enabled) {
            mainHandler.post { onComplete(false) }
            return
        }
        val appContext = context.applicationContext
        io.execute {
            val changed = pull(appContext)
            mainHandler.post { onComplete(changed) }
        }
    }

    // ------------------------------------------------------------------ http

    private fun conversationsUrl() =
        baseUrl.toHttpUrlOrNull()?.newBuilder()?.addPathSegment("conversations")?.build()

    private fun conversationUrl(id: String) =
        conversationsUrl()?.newBuilder()?.addPathSegment(id)?.build()

    private fun authorized(request: Request.Builder): Request.Builder =
        request.header("Authorization", "Bearer $token")

    private fun putConversation(conversation: Conversation) {
        val url = conversationUrl(conversation.id) ?: return
        val body = ConversationStore.toJson(conversation).toString().toRequestBody(JSON)
        val request = authorized(Request.Builder().url(url)).put(body).build()
        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val text = runCatching { response.body?.string().orEmpty() }.getOrDefault("")
                    EventLog.add("Conversation push failed: HTTP ${response.code} ${text.take(120)}")
                }
            }
        } catch (e: Exception) {
            EventLog.add("Conversation push failed: ${e.message}")
        }
    }

    private fun deleteConversation(conversationId: String) {
        val url = conversationUrl(conversationId) ?: return
        val request = authorized(Request.Builder().url(url)).delete().build()
        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    EventLog.add("Conversation delete failed: HTTP ${response.code}")
                }
            }
        } catch (e: Exception) {
            EventLog.add("Conversation delete failed: ${e.message}")
        }
    }

    private fun pull(context: Context): Boolean {
        val url = conversationsUrl() ?: return false
        val request = authorized(Request.Builder().url(url)).get().build()
        return try {
            client.newCall(request).execute().use { response ->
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
