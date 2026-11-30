package dev.jude.assistant.backend

import dev.jude.contracts.ListDto
import dev.jude.contracts.MemoryDto
import dev.jude.contracts.MemorySuggestionDto
import dev.jude.contracts.NoteDto
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject

/**
 * Authenticated reads and writes for the Knowledge tab. Uses [BackendHttp] like the rest of the
 * app, so certificate pinning, base URL, and the bearer token behave exactly as they do for chat.
 * Callbacks run on an OkHttp thread; callers post to the UI thread themselves.
 */
class KnowledgeApi(connection: BackendConnection?) {

    private val connection = connection

    private val client = BackendHttp.client(
        connection,
        connectTimeoutMs = 5_000,
        readTimeoutMs = 15_000,
        callTimeoutMs = 20_000,
    )

    val isConfigured: Boolean get() = connection?.isConfigured == true

    /** Fetches memories, suggestions, notes, and grouped lists together; one failure fails the load. */
    fun load(callback: (Result<KnowledgeSnapshot>) -> Unit) {
        if (!isConfigured) {
            callback(Result.failure(IllegalStateException("Not paired.")))
            return
        }
        val memories = AtomicReference<List<MemoryDto>>(emptyList())
        val suggestions = AtomicReference<List<MemorySuggestionDto>>(emptyList())
        val notes = AtomicReference<List<NoteDto>>(emptyList())
        val lists = AtomicReference<List<ListDto>>(emptyList())
        val failure = AtomicReference<Throwable?>(null)
        val remaining = AtomicInteger(4)

        val finish: () -> Unit = {
            if (remaining.decrementAndGet() == 0) {
                val error = failure.get()
                if (error != null) {
                    callback(Result.failure(error))
                } else {
                    callback(
                        Result.success(
                            KnowledgeSnapshot(
                                memories = memories.get(),
                                notes = notes.get(),
                                lists = lists.get(),
                                suggestions = suggestions.get(),
                            ),
                        ),
                    )
                }
            }
        }

        fetch(
            "/memories",
            onSuccess = {
                runCatching { KnowledgeJson.memories(it) }
                    .fold(
                        onSuccess = { value -> memories.set(value) },
                        onFailure = { failure.compareAndSet(null, it) },
                    )
                finish()
            },
            onFailure = {
                failure.compareAndSet(null, it)
                finish()
            },
        )
        fetch(
            "/memories/suggestions",
            onSuccess = {
                runCatching { KnowledgeJson.suggestions(it) }
                    .fold(
                        onSuccess = { value -> suggestions.set(value) },
                        onFailure = { failure.compareAndSet(null, it) },
                    )
                finish()
            },
            onFailure = {
                failure.compareAndSet(null, it)
                finish()
            },
        )
        fetch(
            "/notes",
            onSuccess = {
                runCatching { KnowledgeJson.notes(it) }
                    .fold(
                        onSuccess = { value -> notes.set(value) },
                        onFailure = { failure.compareAndSet(null, it) },
                    )
                finish()
            },
            onFailure = {
                failure.compareAndSet(null, it)
                finish()
            },
        )
        fetch(
            "/lists",
            onSuccess = {
                runCatching { KnowledgeJson.lists(it) }
                    .fold(
                        onSuccess = { value -> lists.set(value) },
                        onFailure = { failure.compareAndSet(null, it) },
                    )
                finish()
            },
            onFailure = {
                failure.compareAndSet(null, it)
                finish()
            },
        )
    }

    fun updateMemory(key: String, value: String, callback: (Result<Unit>) -> Unit) {
        val body = JSONObject().put("value", value).toString()
        write("PUT", "/memories/${segment(key)}", body, callback)
    }

    fun deleteMemory(key: String, callback: (Result<Unit>) -> Unit) {
        write("DELETE", "/memories/${segment(key)}", null, callback)
    }

    /** Accepting with [value] stores that edit instead of the suggested text. */
    fun acceptSuggestion(id: Long, value: String?, callback: (Result<Unit>) -> Unit) {
        val body = if (value == null) "{}" else JSONObject().put("value", value).toString()
        write("POST", "/memories/suggestions/$id/accept", body, callback)
    }

    fun dismissSuggestion(id: Long, callback: (Result<Unit>) -> Unit) {
        write("DELETE", "/memories/suggestions/$id", null, callback)
    }

    fun saveNote(title: String, body: String, callback: (Result<Unit>) -> Unit) {
        val payload = JSONObject().put("title", title).put("body", body).toString()
        write("POST", "/notes", payload, callback)
    }

    fun deleteNote(title: String, callback: (Result<Unit>) -> Unit) {
        write("DELETE", "/notes?title=${query(title)}", null, callback)
    }

    fun addListItem(list: String, text: String, callback: (Result<Unit>) -> Unit) {
        val payload = JSONObject().put("text", text).toString()
        write("POST", "/lists/${segment(list)}/items", payload, callback)
    }

    fun setItemDone(list: String, id: Long, done: Boolean, callback: (Result<Unit>) -> Unit) {
        val payload = JSONObject().put("done", done).toString()
        write("POST", "/lists/${segment(list)}/items/$id/done", payload, callback)
    }

    fun deleteItem(list: String, id: Long, callback: (Result<Unit>) -> Unit) {
        write("DELETE", "/lists/${segment(list)}/items/$id", null, callback)
    }

    private fun fetch(
        path: String,
        onSuccess: (String) -> Unit,
        onFailure: (Throwable) -> Unit,
    ) {
        val active = connection
        if (active == null) {
            onFailure(IllegalStateException("Not paired."))
            return
        }
        val request = BackendHttp.request(active, path).get().build()
        client.newCall(request).enqueue(respond(onSuccess, onFailure))
    }

    private fun write(
        method: String,
        path: String,
        body: String?,
        callback: (Result<Unit>) -> Unit,
    ) {
        val active = connection
        if (active == null) {
            callback(Result.failure(IllegalStateException("Not paired.")))
            return
        }
        val builder = BackendHttp.request(active, path)
        val requestBody = body?.toRequestBody(JSON)
        when (method) {
            "DELETE" -> if (requestBody != null) builder.delete(requestBody) else builder.delete()
            else -> builder.method(method, requestBody)
        }
        val onResult: (String) -> Unit = { callback(Result.success(Unit)) }
        val onError: (Throwable) -> Unit = { callback(Result.failure(it)) }
        client.newCall(builder.build()).enqueue(respond(onResult, onError))
    }

    private fun respond(
        onSuccess: (String) -> Unit,
        onFailure: (Throwable) -> Unit,
    ): Callback = object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (call.isCanceled()) return
            onFailure(IOException(e.message ?: "knowledge request failed", e))
        }

        override fun onResponse(call: Call, response: Response) {
            response.use { r ->
                val raw = runCatching { r.body?.string().orEmpty() }.getOrDefault("")
                if (!r.isSuccessful) {
                    onFailure(IOException(message(r.code, raw)))
                    return
                }
                onSuccess(raw)
            }
        }
    }

    private fun message(code: Int, raw: String): String {
        val detail = runCatching { JSONObject(raw).optString("error") }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
        return detail ?: "backend HTTP $code"
    }

    private fun segment(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private fun query(value: String): String = URLEncoder.encode(value, "UTF-8")

    private companion object {
        val JSON = "application/json".toMediaType()
    }
}
