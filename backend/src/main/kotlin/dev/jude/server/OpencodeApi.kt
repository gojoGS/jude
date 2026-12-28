package dev.jude.server

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.Base64

/**
 * The OpenCode HTTP surface this backend uses, isolated from process supervision so it can be tested
 * against a stub server. Authentication is read per call because the password changes on respawn.
 */
class OpencodeApi(
    private val base: String,
    private val password: () -> String?,
    private val requestTimeout: Duration = Duration.ofSeconds(REQUEST_TIMEOUT_SECONDS),
    private val promptTimeout: Duration = Duration.ofSeconds(PROMPT_TIMEOUT_SECONDS),
    private val http: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(5))
        .build(),
) {
    suspend fun request(
        method: String,
        path: String,
        body: JsonElement? = null,
        timeout: Duration = requestTimeout,
    ): OcResponse =
        withContext(Dispatchers.IO) {
            val pass = password()
                ?: return@withContext OcResponse(false, 503, null, "OpenCode server not ready")
            val builder = HttpRequest.newBuilder(URI.create(base + path))
                .timeout(timeout)
                .header("authorization", basic(pass))
            if (body != null) {
                builder.header("content-type", "application/json")
                builder.method(method, HttpRequest.BodyPublishers.ofString(body.toString()))
            } else {
                builder.method(method, HttpRequest.BodyPublishers.noBody())
            }
            try {
                val response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString())
                val text = response.body()
                val json = runCatching {
                    if (text.isBlank()) null else dev.jude.contracts.JudeJson.decodeFromString<JsonObject>(text)
                }.getOrNull()
                OcResponse(response.statusCode() in 200..299, response.statusCode(), json, text)
            } catch (
                // The local OpenCode HTTP call fails through any layer; the response reports it.
                @Suppress("TooGenericExceptionCaught") err: Exception,
            ) {
                OcResponse(false, 0, null, err.message ?: "network error")
            }
        }

    /** MCP server name -> connection state. Empty when the call fails. */
    suspend fun servers(): Map<String, String> {
        val res = request("GET", "/api/mcp")
        if (!res.ok) return emptyMap()
        val data = res.json?.get("data") as? JsonArray ?: return emptyMap()
        return buildMap {
            for (entry in data) {
                val server = entry as? JsonObject
                val name = (server?.get("name") as? JsonPrimitive)?.content
                if (server == null || name == null) continue
                val state = ((server["status"] as? JsonObject)?.get("status") as? JsonPrimitive)?.content
                if (state != null) put(name, state)
            }
        }
    }

    suspend fun createSession(workspace: String, agent: String): OcResponse = request(
        "POST",
        "/api/session",
        buildJsonObject {
            put("location", buildJsonObject { put("directory", workspace) })
            put("agent", agent)
        },
    )

    /** One session's current state; 404 means the stored session no longer exists. */
    suspend fun session(id: String): OcResponse = request("GET", "/api/session/$id")

    suspend fun prompt(sessionId: String, text: String, files: List<JsonObject>): OcResponse {
        val body = buildJsonObject {
            put("text", text)
            if (files.isNotEmpty()) put("files", JsonArray(files))
        }
        // The prompt call stays open for the whole agent execution, so it uses the long timeout
        // instead of the short control-request limit. The turn watcher owns the idle deadline.
        return request("POST", "/api/session/$sessionId/prompt", body, promptTimeout)
    }

    suspend fun interrupt(sessionId: String): OcResponse =
        request("POST", "/api/session/$sessionId/interrupt", buildJsonObject { })

    /** Enabled chat models for a workspace. */
    suspend fun models(workspace: String): OcResponse =
        request("GET", "/api/model?location%5Bdirectory%5D=${encode(workspace)}")

    /** Agents configured for a workspace; carries each agent's pinned model and step limit. */
    suspend fun agents(workspace: String): OcResponse =
        request("GET", "/api/agent?location%5Bdirectory%5D=${encode(workspace)}")

    /**
     * Switches a live session's model. OpenCode accepts the request asynchronously and does not
     * reject unknown names, so callers validate against [models] before storing a selection.
     */
    suspend fun switchModel(sessionId: String, providerID: String, modelID: String, variant: String?): OcResponse =
        request(
            "POST",
            "/api/session/$sessionId/model",
            buildJsonObject {
                put(
                    "model",
                    buildJsonObject {
                        put("id", modelID)
                        put("providerID", providerID)
                        if (!variant.isNullOrBlank()) put("variant", variant)
                    },
                )
            },
        )

    /** Every message in the session, newest first. Used to read per-turn cost and token counts. */
    suspend fun messages(sessionId: String): OcResponse =
        request("GET", "/api/session/$sessionId/message")

    suspend fun title(sessionId: String): String? {
        val res = request("GET", "/api/session/$sessionId")
        if (!res.ok) return null
        val data = res.json?.get("data") as? JsonObject ?: return null
        return (data["title"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
    }

    /**
     * Reads the event stream until the server closes it. Returns normally on end of stream; the caller
     * decides whether to reconnect.
     */
    suspend fun streamEvents(onEvent: suspend (type: String, data: JsonObject) -> Unit) =
        withContext(Dispatchers.IO) {
            val pass = password() ?: throw IOException("OpenCode password not available")
            val request = HttpRequest.newBuilder(URI.create("$base/api/event"))
                .header("authorization", basic(pass))
                .header("accept", "text/event-stream")
                .GET()
                .build()
            val response = http.send(request, HttpResponse.BodyHandlers.ofInputStream())
            if (response.statusCode() != 200) {
                throw IOException("event stream HTTP ${response.statusCode()}")
            }
            response.body().bufferedReader().use { reader ->
                val buffer = StringBuilder()
                while (true) {
                    val line = reader.readLine() ?: break
                    when {
                        line.isEmpty() -> {
                            if (buffer.isNotEmpty()) {
                                val payload = buffer.toString()
                                buffer.setLength(0)
                                dispatch(payload, onEvent)
                            }
                        }

                        line.startsWith("data:") -> {
                            if (buffer.isNotEmpty()) buffer.append('\n')
                            buffer.append(line.removePrefix("data:").trimStart())
                        }
                    }
                }
            }
        }

    private suspend fun dispatch(payload: String, onEvent: suspend (String, JsonObject) -> Unit) {
        val event = runCatching {
            dev.jude.contracts.JudeJson.decodeFromString<JsonObject>(payload)
        }.getOrNull() ?: return
        val type = (event["type"] as? JsonPrimitive)?.content ?: return
        val data = event["data"] as? JsonObject ?: return
        onEvent(type, data)
    }

    private fun basic(pass: String): String =
        "Basic " + Base64.getEncoder().encodeToString("opencode:$pass".toByteArray(Charsets.UTF_8))

    private fun encode(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8).replace("+", "%20")

    companion object {
        const val REQUEST_TIMEOUT_SECONDS = 30L
        const val PROMPT_TIMEOUT_SECONDS = 600L
    }
}
