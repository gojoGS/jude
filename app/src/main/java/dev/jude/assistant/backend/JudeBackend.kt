package dev.jude.assistant.backend

import dev.jude.assistant.conversation.ChatTransport
import dev.jude.assistant.conversation.TurnUsage
import dev.jude.assistant.diagnostics.EventLog
import dev.jude.assistant.diagnostics.HealthJson
import dev.jude.assistant.diagnostics.HealthProbe
import dev.jude.contracts.AttachmentInfo
import dev.jude.contracts.AttachmentPayload
import dev.jude.contracts.Card
import dev.jude.contracts.ChatRequest
import dev.jude.contracts.ConversationsResponse
import dev.jude.contracts.JudeJson
import dev.jude.contracts.TurnContext
import dev.jude.contracts.TurnEvent
import dev.jude.contracts.WireEvents
import java.io.File
import java.io.IOException
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject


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
 * A failure with no HTTP response: refused connection, timeout, DNS, or TLS. Only this class of
 * failure is queued in the offline outbox; an HTTP error is shown as an error.
 */
class BackendUnreachableException(message: String, cause: Throwable? = null) :
    java.io.IOException(message, cause)

/**
 * Thin client for the Jude JVM backend (`backend/`).
 *
 * `/chat` streams Server-Sent Events: `start`, then `delta` text fragments, then one terminal
 * event (`done`, `cancelled`, `error`). Frames are decoded into the shared [TurnEvent] contract.
 * Reading happens on an OkHttp thread; callers must post to the UI thread themselves.
 */
class JudeBackend(
    private val connection: BackendConnection?,
    /**
     * Built off the caller's thread right before the request: reading the calendar and cached
     * location blocks, so a UI turn must not do it inline. Null sends no context.
     */
    private val turnContext: (() -> JSONObject?)? = null,
) : ChatTransport {

    /** Plain URL/token construction, used by tests and by callers that already resolved one. */
    constructor(baseUrl: String, token: String) : this(
        BackendConnection(baseUrl, token, BackendSource.SAVED),
    )

    interface Listener {
        fun onStart()

        fun onDelta(delta: String)

        /** [name] is OpenCode's raw tool name; the UI owns the friendly mapping. */
        fun onTool(name: String, running: Boolean) {}

        /** Reported cost/tokens for the reply; never spoken. */
        fun onUsage(usage: TurnUsage) {}

        /** Informational transcript line, such as a reset session; never spoken. */
        fun onNotice(text: String) {}

        /** One earlier conversation the agent recalled; drawn as a chip that opens it. */
        fun onRecall(conversationId: String, title: String, updatedAt: Long, snippet: String) {}

        /** A structured card for the reply; drawn above the text and never spoken. */
        fun onCard(card: Card) {}

        /** A write the backend made for the user; appended to the phone's action history. */
        fun onActionLog(tool: String, summary: String, ok: Boolean) {}

        fun onDone(text: String)

        fun onCancelled(text: String)

        fun onError(message: String)

        /**
         * The request never reached an HTTP response (refused, timeout, DNS, TLS). The default
         * keeps every other listener's behaviour unchanged.
         */
        fun onUnreachable(message: String) = onError(message)
    }

    private val client = BackendHttp.client(
        connection,
        connectTimeoutMs = 15_000,
        readTimeoutMs = 0,
        // Attachment turns can be ~11 MB of Base64 JSON.
        writeTimeoutMs = 60_000,
        pingIntervalMs = 20_000,
    )

    @Volatile
    private var chatCall: Call? = null

    /** Invalidates a queued send when the user cancels before the context is ready. */
    @Volatile
    private var chatGeneration = 0

    private val contextIo = java.util.concurrent.Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "jude-turn-context").apply { isDaemon = true }
    }

    val isConfigured: Boolean get() = connection?.isConfigured == true

    /** Short timeouts: this runs every few seconds while the conversation screen is visible. */
    private val probeClient = BackendHttp.client(
        connection,
        connectTimeoutMs = 1_500,
        readTimeoutMs = 2_000,
        callTimeoutMs = 4_000,
    )

    private fun authorized(path: String): Request.Builder {
        val active = connection ?: error("not paired")
        return BackendHttp.request(active, path)
    }

    /** The chat client has no read timeout for SSE; the settings screen must not hang forever. */
    private val settingsClient = BackendHttp.client(
        connection,
        connectTimeoutMs = 5_000,
        readTimeoutMs = 15_000,
        callTimeoutMs = 20_000,
    )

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
        val request = authorized("/health")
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

    /**
     * Typed `/health` for Diagnostics. [probe] above stays boolean-only for the conversation hint;
     * this variant keeps the body so the readiness flags and latency can be shown. The callback
     * runs on an OkHttp thread.
     */
    fun health(callback: (Result<HealthProbe>) -> Unit) {
        if (!isConfigured) {
            callback(
                Result.failure(
                    IllegalStateException("Not paired. Open Settings → Connection."),
                ),
            )
            return
        }
        val request = authorized("/health").get().build()
        val started = System.nanoTime()
        probeClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (call.isCanceled()) return
                callback(Result.failure(IOException(e.message ?: "/health failed", e)))
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { r ->
                    val latencyMs = (System.nanoTime() - started) / 1_000_000L
                    if (!r.isSuccessful) {
                        callback(Result.failure(IOException("backend HTTP ${r.code}")))
                        return
                    }
                    val raw = runCatching { r.body?.string().orEmpty() }.getOrDefault("")
                    runCatching { HealthJson.parse(raw) }.fold(
                        onSuccess = {
                            callback(Result.success(HealthProbe(it, latencyMs)))
                        },
                        onFailure = {
                            callback(Result.failure(IOException("unreadable /health response", it)))
                        },
                    )
                }
            }
        })
    }

    /** Uploads the bytes once; the returned id is content-addressed and safe to cache. */
    override fun uploadAttachment(attachment: ChatAttachment, onResult: (Result<String>) -> Unit) {
        if (!isConfigured) {
            onResult(Result.failure(IllegalStateException("Not paired. Open Settings → Connection.")))
            return
        }
        val payload = JudeJson.encodeToString(
            AttachmentPayload.serializer(),
            AttachmentPayload(name = attachment.name, mime = attachment.mime, data = attachment.base64),
        )
        val request = authorized("/attachments")
            .post(payload.toRequestBody(JSON))
            .build()
        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (call.isCanceled()) return
                onResult(
                    Result.failure(
                        BackendUnreachableException(
                            e.message ?: "attachment upload failed",
                            e,
                        ),
                    ),
                )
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
                    val id = runCatching {
                        JudeJson.decodeFromString(AttachmentInfo.serializer(), body).id
                    }.getOrNull()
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
            onResult(Result.failure(IllegalStateException("Not paired. Open Settings → Connection.")))
            return
        }
        if (id.isBlank()) {
            onResult(Result.failure(IllegalArgumentException("Missing attachment id")))
            return
        }
        val request = authorized("/attachments/$id")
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
        requestId: String?,
    ) {
        if (!isConfigured) {
            listener.onError("Not paired. Open Settings → Connection and pair with your laptop.")
            return
        }
        val generation = ++chatGeneration
        val provider = turnContext
        if (provider == null) {
            sendChat(
                generation,
                conversationId,
                text,
                attachment,
                language,
                context = null,
                requestId = requestId,
                listener = listener,
            )
            return
        }
        contextIo.execute {
            if (generation != chatGeneration) return@execute
            val context = runCatching { provider() }.getOrNull()
            sendChat(
                generation,
                conversationId,
                text,
                attachment,
                language,
                context,
                requestId,
                listener,
            )
        }
    }

    // One parameter per field of the chat request; callers use named arguments.
    @Suppress("LongParameterList")
    private fun sendChat(
        generation: Int,
        conversationId: String,
        text: String,
        attachment: ChatAttachment?,
        language: String?,
        context: JSONObject?,
        requestId: String?,
        listener: Listener,
    ) {
        if (generation != chatGeneration) return
        val contextPayload = context?.let { raw ->
            runCatching {
                JudeJson.decodeFromJsonElement(
                    TurnContext.serializer(),
                    JudeJson.parseToJsonElement(raw.toString()),
                )
            }.getOrNull()
        }
        val message = ChatRequest(
            conversationId = conversationId,
            text = text,
            language = language?.takeIf { it.isNotBlank() },
            requestId = requestId?.takeIf { it.isNotBlank() },
            context = contextPayload,
        )
        val payload = when {
            attachment == null -> message
            !attachment.id.isNullOrBlank() -> message.copy(attachmentId = attachment.id)
            else -> message.copy(
                attachment = AttachmentPayload(
                    name = attachment.name,
                    mime = attachment.mime,
                    data = attachment.base64,
                ),
            )
        }
        val body = JudeJson.encodeToString(ChatRequest.serializer(), payload).toRequestBody(JSON)
        val request = authorized("/chat")
            .post(body)
            .build()

        val call = client.newCall(request)
        chatCall = call
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (call.isCanceled()) return
                EventLog.add("Backend chat failure: ${e.javaClass.simpleName}: ${e.message}")
                // No HTTP response: the outbox may queue the turn instead of showing an error.
                listener.onUnreachable(e.message ?: "network error")
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { r -> consumeStream(call, r, listener) }
            }
        })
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
                val event = decodeEvent(line)
                if (event != null && dispatch(event, full, listener)) {
                    sawTerminal = true
                    return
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

    private fun decodeEvent(line: String): TurnEvent? = line.takeIf { it.startsWith("data:") }
        ?.substring(5)?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?.let { raw ->
            runCatching { JudeJson.decodeFromString(TurnEvent.serializer(), raw) }.getOrNull()
        }

    /** Forwards one event; true when it ends the turn. */
    private fun dispatch(event: TurnEvent, full: StringBuilder, listener: Listener): Boolean =
        when (event) {
            is TurnEvent.Start -> {
                listener.onStart()
                false
            }
            is TurnEvent.Delta -> {
                if (event.text.isNotEmpty()) {
                    full.append(event.text)
                    listener.onDelta(event.text)
                }
                false
            }
            is TurnEvent.Tool -> {
                if (event.name.isNotEmpty()) {
                    listener.onTool(event.name, event.phase != WireEvents.FINISHED)
                }
                false
            }
            is TurnEvent.Notice -> {
                if (event.text.isNotEmpty()) listener.onNotice(event.text)
                false
            }
            is TurnEvent.Recall -> {
                listener.onRecall(
                    event.conversationId,
                    event.title,
                    event.updatedAt,
                    event.snippet,
                )
                false
            }
            is TurnEvent.CardEvent -> {
                listener.onCard(event.card)
                false
            }
            is TurnEvent.ActionLog -> {
                if (event.tool.isNotEmpty()) {
                    listener.onActionLog(event.tool, event.summary, event.ok)
                }
                false
            }
            is TurnEvent.Usage -> {
                listener.onUsage(
                    TurnUsage(
                        costUsd = event.costUsd.takeIf { it.isFinite() && it > 0.0 } ?: 0.0,
                        inputTokens = event.inputTokens.coerceAtLeast(0L),
                        outputTokens = event.outputTokens.coerceAtLeast(0L),
                        cachedInputTokens = event.cachedInputTokens.coerceAtLeast(0L),
                    ),
                )
                false
            }
            is TurnEvent.Done -> {
                listener.onDone(event.text.ifEmpty { full.toString() })
                true
            }
            is TurnEvent.Cancelled -> {
                listener.onCancelled(event.text.ifEmpty { full.toString() })
                true
            }
            is TurnEvent.Failed -> {
                listener.onError(event.message.ifEmpty { "backend error" })
                true
            }
        }

    override fun cancel(conversationId: String) {
        chatGeneration++
        chatCall?.cancel()
        chatCall = null
        if (!isConfigured) return
        val payload = JSONObject().put("conversationId", conversationId).toString().toRequestBody(JSON)
        val request = authorized("/chat/cancel")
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
        val request = authorized("/conversations")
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
                            JudeJson.decodeFromString(ConversationsResponse.serializer(), raw)
                        }.getOrNull()
                        if (conversations != null) {
                            for (item in conversations.conversations) {
                                val id = item.id
                                val title = item.title.orEmpty().trim()
                                if (id.isNotEmpty() && title.isNotEmpty()) put(id, title)
                            }
                        }
                    }
                    callback(map)
                }
            }
        })
    }

    // ------------------------------------------------------- assistant settings

    fun assistantSettings(callback: (Result<AssistantSettings>) -> Unit) {
        settingsRequest("GET", "/assistant/settings", null, callback)
    }

    /** Null clears the override and lets the agent's configured model apply again. */
    fun setAssistantModel(
        model: ModelSelection?,
        callback: (Result<AssistantSettings>) -> Unit,
    ) {
        val body = JSONObject().put("model", AssistantSettingsJson.selectionJson(model))
        settingsRequest("PUT", "/assistant/model", body, callback)
    }

    fun setAssistantSteps(steps: Int, callback: (Result<AssistantSettings>) -> Unit) {
        val body = JSONObject().put("steps", steps)
        settingsRequest("PUT", "/assistant/steps", body, callback)
    }

    /** Plain-text preferences applied to every turn; an empty string clears them. */
    fun setAssistantInstructions(text: String, callback: (Result<AssistantSettings>) -> Unit) {
        val body = JSONObject().put("instructions", text)
        settingsRequest("PUT", "/assistant/instructions", body, callback)
    }

    private fun settingsRequest(
        method: String,
        path: String,
        body: JSONObject?,
        callback: (Result<AssistantSettings>) -> Unit,
    ) {
        if (!isConfigured) {
            callback(Result.failure(IllegalStateException("Not paired. Open Settings → Connection.")))
            return
        }
        val builder = authorized(path)
        if (body == null) {
            builder.get()
        } else {
            builder.method(method, body.toString().toRequestBody(JSON))
        }
        settingsClient.newCall(builder.build()).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (call.isCanceled()) return
                callback(Result.failure(IOException(e.message ?: "settings request failed", e)))
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { r ->
                    val raw = runCatching { r.body?.string().orEmpty() }.getOrDefault("")
                    if (!r.isSuccessful) {
                        val message = runCatching { JSONObject(raw).optString("error") }
                            .getOrNull()
                            ?.takeIf { it.isNotBlank() }
                            ?: "backend HTTP ${r.code}"
                        callback(Result.failure(IOException(message)))
                        return
                    }
                    val parsed = runCatching { AssistantSettingsJson.parse(raw) }
                    parsed.fold(
                        onSuccess = { callback(Result.success(it)) },
                        onFailure = { callback(Result.failure(it)) },
                    )
                }
            }
        })
    }

    fun resetConversation(conversationId: String) {
        if (!isConfigured) return
        val payload = JSONObject().put("conversationId", conversationId).toString().toRequestBody(JSON)
        val request = authorized("/conversation/reset")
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
