package dev.jude.assistant

import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** A file queued with the next chat turn, already Base64 encoded for the backend. */
data class ChatAttachment(
    val name: String,
    val mime: String,
    val size: Long,
    val base64: String,
    /** Backend id once uploaded; null means upload before the first chat that uses it. */
    val id: String? = null,
)

/**
 * SSE `type` values, mirrored from contracts' WireEvents. SseEventTest pins them together, so the
 * app stays free of the serialization runtime.
 */
internal object SseEvent {
    const val START = "start"
    const val DELTA = "delta"
    const val TOOL = "tool"
    const val DONE = "done"
    const val FAILED = "error"
    const val CANCELLED = "cancelled"
    const val RUNNING = "running"
    const val FINISHED = "finished"

    val ALL = setOf(START, DELTA, TOOL, DONE, FAILED, CANCELLED)
}

/**
 * Thin client for the Jude JVM backend (`backend/`).
 *
 * `/chat` streams Server-Sent Events: `start`, then `delta` text fragments, then one terminal
 * event (`done`, `cancelled`, `error`). Reading happens on an OkHttp thread; callers must post to
 * the UI thread themselves.
 */
class JudeBackend(private val baseUrl: String, private val token: String) : ChatTransport {

    interface Listener {
        fun onStart()

        fun onDelta(delta: String)

        /** [name] is OpenCode's raw tool name; the UI owns the friendly mapping. */
        fun onTool(name: String, running: Boolean) {}

        fun onDone(text: String)

        fun onCancelled(text: String)

        fun onError(message: String)
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        // Attachment turns can be ~11 MB of Base64 JSON.
        .writeTimeout(60, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var chatCall: Call? = null

    val isConfigured: Boolean get() = baseUrl.isNotBlank() && token.isNotBlank()

    /** Short timeouts: this runs every few seconds while the conversation screen is visible. */
    private val probeClient = OkHttpClient.Builder()
        .connectTimeout(1500, TimeUnit.MILLISECONDS)
        .readTimeout(2000, TimeUnit.MILLISECONDS)
        .callTimeout(4, TimeUnit.SECONDS)
        .build()

    /**
     * Cheap `/health` probe (unauthenticated liveness). The result only drives UI hints: a failed
     * probe never blocks a real turn, it just stops the app from promising a voice turn it cannot
     * complete because the laptop or Tailscale is down.
     */
    fun probe(callback: (Boolean) -> Unit) {
        if (!isConfigured) {
            callback(false)
            return
        }
        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/health")
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        probeClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                callback(false)
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { callback(it.isSuccessful) }
            }
        })
    }

    /** Uploads the bytes once; the returned id is content-addressed and safe to cache. */
    override fun uploadAttachment(attachment: ChatAttachment, onResult: (Result<String>) -> Unit) {
        if (!isConfigured) {
            onResult(Result.failure(IllegalStateException("Backend not configured. Add it in Settings > Integrations.")))
            return
        }
        val payload = JSONObject()
            .put("name", attachment.name)
            .put("mime", attachment.mime)
            .put("data", attachment.base64)
        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/attachments")
            .header("Authorization", "Bearer $token")
            .post(payload.toString().toRequestBody(JSON))
            .build()
        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (call.isCanceled()) return
                onResult(Result.failure(IOException(e.message ?: "attachment upload failed", e)))
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { r ->
                    val body = runCatching { r.body?.string().orEmpty() }.getOrDefault("")
                    if (!r.isSuccessful) {
                        onResult(
                            Result.failure(
                                IOException("backend HTTP ${r.code}: ${body.take(160)}"),
                            ),
                        )
                        return
                    }
                    val id = runCatching { JSONObject(body).optString("id") }.getOrNull()
                    if (id.isNullOrBlank()) {
                        onResult(Result.failure(IOException("backend returned no attachment id")))
                    } else {
                        onResult(Result.success(id))
                    }
                }
            }
        })
    }

    /**
     * Fetches the stored bytes for a content-addressed attachment id and writes them to `target`.
     * Runs on an OkHttp thread; callers must post the result to the UI thread themselves.
     */
    fun downloadAttachment(id: String, target: File, onResult: (Result<Unit>) -> Unit) {
        if (!isConfigured) {
            onResult(Result.failure(IllegalStateException("Backend not configured. Add it in Settings > Integrations.")))
            return
        }
        if (id.isBlank()) {
            onResult(Result.failure(IllegalArgumentException("Missing attachment id")))
            return
        }
        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/attachments/$id")
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (call.isCanceled()) return
                onResult(Result.failure(IOException(e.message ?: "attachment download failed", e)))
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { r ->
                    if (!r.isSuccessful) {
                        val body = runCatching { r.body?.string().orEmpty() }.getOrDefault("")
                        onResult(
                            Result.failure(
                                IOException("backend HTTP ${r.code}: ${body.take(160)}"),
                            ),
                        )
                        return
                    }
                    val body = r.body
                    if (body == null) {
                        onResult(Result.failure(IOException("empty attachment response")))
                        return
                    }
                    val written = runCatching {
                        target.parentFile?.mkdirs()
                        // Write beside the target, then rename: a half-written file never looks
                        // like a finished cache hit.
                        val temp = File(target.parentFile, target.name + ".part")
                        try {
                            body.byteStream().use { input ->
                                temp.outputStream().use { output -> input.copyTo(output) }
                            }
                            if (temp.length() <= 0L) throw IOException("attachment is empty")
                            if (!temp.renameTo(target)) {
                                target.delete()
                                if (!temp.renameTo(target)) {
                                    throw IOException("could not store attachment")
                                }
                            }
                        } catch (e: IOException) {
                            temp.delete()
                            throw e
                        }
                    }
                    written.fold(
                        onSuccess = { onResult(Result.success(Unit)) },
                        onFailure = { onResult(Result.failure(it)) },
                    )
                }
            }
        })
    }

    override fun chat(
        conversationId: String,
        text: String,
        attachment: ChatAttachment?,
        language: String?,
        listener: Listener,
    ) {
        if (!isConfigured) {
            listener.onError("Backend not configured. Add it in Settings > Integrations.")
            return
        }
        val payload = JSONObject()
            .put("conversationId", conversationId)
            .put("text", text)
        if (!language.isNullOrBlank()) payload.put("language", language)
        if (attachment != null) {
            val json = JSONObject()
                .put("name", attachment.name)
                .put("mime", attachment.mime)
            if (!attachment.id.isNullOrBlank()) {
                payload.put("attachmentId", attachment.id)
            } else {
                json.put("data", attachment.base64)
                payload.put("attachment", json)
            }
        }
        val body = payload.toString().toRequestBody(JSON)
        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/chat")
            .header("Authorization", "Bearer $token")
            .post(body)
            .build()

        chatCall = client.newCall(request).also { call ->
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (call.isCanceled()) return
                    EventLog.add("Backend chat failure: ${e.javaClass.simpleName}: ${e.message}")
                    listener.onError(e.message ?: "network error")
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { r -> consumeStream(call, r, listener) }
                }
            })
        }
    }

    private fun consumeStream(call: Call, response: Response, listener: Listener) {
        if (!response.isSuccessful) {
            val body = runCatching { response.body?.string().orEmpty() }.getOrDefault("")
            listener.onError("backend HTTP ${response.code}: ${body.take(160)}")
            return
        }
        val source = response.body?.source() ?: run {
            listener.onError("empty backend response")
            return
        }
        val full = StringBuilder()
        var sawTerminal = false
        try {
            while (!call.isCanceled()) {
                val line = source.readUtf8Line() ?: break
                if (!line.startsWith("data:")) continue
                val raw = line.substring(5).trim()
                if (raw.isEmpty()) continue
                val json = runCatching { JSONObject(raw) }.getOrNull() ?: continue
                when (json.optString("type")) {
                    SseEvent.START -> listener.onStart()
                    SseEvent.DELTA -> {
                        val delta = json.optString("text")
                        if (delta.isNotEmpty()) {
                            full.append(delta)
                            listener.onDelta(delta)
                        }
                    }
                    SseEvent.TOOL -> {
                        val name = json.optString("name")
                        if (name.isNotEmpty()) {
                            listener.onTool(name, json.optString("phase") != SseEvent.FINISHED)
                        }
                    }
                    SseEvent.DONE -> {
                        sawTerminal = true
                        listener.onDone(json.optString("text").ifEmpty { full.toString() })
                        return
                    }
                    SseEvent.CANCELLED -> {
                        sawTerminal = true
                        listener.onCancelled(json.optString("text").ifEmpty { full.toString() })
                        return
                    }
                    SseEvent.FAILED -> {
                        sawTerminal = true
                        listener.onError(json.optString("message").ifEmpty { "backend error" })
                        return
                    }
                }
            }
        } catch (e: IOException) {
            if (!call.isCanceled()) {
                EventLog.add("Backend stream error: ${e.message}")
                listener.onError(e.message ?: "stream error")
            }
            return
        }
        if (!sawTerminal && !call.isCanceled()) {
            listener.onDone(full.toString())
        }
    }

    override fun cancel(conversationId: String) {
        chatCall?.cancel()
        chatCall = null
        if (!isConfigured) return
        val payload = JSONObject().put("conversationId", conversationId).toString().toRequestBody(JSON)
        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/chat/cancel")
            .header("Authorization", "Bearer $token")
            .post(payload)
            .build()
        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                EventLog.add("Backend cancel failure: ${e.message}")
            }

            override fun onResponse(call: Call, response: Response) {
                response.close()
            }
        })
    }

    /**
     * Fetches the OpenCode-assigned titles for the phone's conversation ids. Called when the list
     * opens; failures are silent because local titles are already usable.
     */
    fun sessionTitles(callback: (Map<String, String>) -> Unit) {
        if (!isConfigured) {
            callback(emptyMap())
            return
        }
        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/conversations")
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                EventLog.add("Backend titles failure: ${e.message}")
                callback(emptyMap())
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { r ->
                    if (!r.isSuccessful) {
                        callback(emptyMap())
                        return
                    }
                    val map = buildMap {
                        val raw = runCatching { r.body?.string().orEmpty() }.getOrDefault("")
                        val conversations = runCatching {
                            JSONObject(raw).optJSONArray("conversations")
                        }.getOrNull()
                        if (conversations != null) {
                            for (i in 0 until conversations.length()) {
                                val item = conversations.optJSONObject(i) ?: continue
                                val id = item.optString("id")
                                val title = item.optString("title").trim()
                                if (id.isNotEmpty() && title.isNotEmpty()) put(id, title)
                            }
                        }
                    }
                    callback(map)
                }
            }
        })
    }

    fun resetConversation(conversationId: String) {
        if (!isConfigured) return
        val payload = JSONObject().put("conversationId", conversationId).toString().toRequestBody(JSON)
        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/conversation/reset")
            .header("Authorization", "Bearer $token")
            .post(payload)
            .build()
        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                EventLog.add("Backend reset failure: ${e.message}")
            }

            override fun onResponse(call: Call, response: Response) {
                response.close()
            }
        })
    }

    companion object {
        private val JSON = "application/json".toMediaType()
    }
}
