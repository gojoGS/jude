package dev.jude.server

import dev.jude.contracts.JudeJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration

/**
 * The tool names one reachable MCP server reported. [total] is the real length of the server's
 * catalog; [names] is capped before it reaches the API so a huge server cannot bloat a response.
 */
data class McpToolListing(val names: List<String>, val total: Int)

/** Reads a server's `tools/list`. Null means the probe failed, never "zero tools". */
fun interface McpToolProbe {
    suspend fun list(server: RemoteMcpServer): McpToolListing?
}

/**
 * A short-lived MCP client over the streamable HTTP transport: initialize, tools/list, close.
 *
 * OpenCode's `/api/mcp` reports connection state only, so this probe is the only way to know which
 * tool names a configured server contributes. It uses one POST per JSON-RPC message, follows the
 * `Mcp-Session-Id` the server hands out, and accepts both JSON and SSE response bodies.
 */
internal class HttpMcpToolProbe(
    private val timeoutMs: Long = 3_000,
    private val http: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(3))
        // A redirect is a different host the user did not name; never forward the bearer token.
        .followRedirects(HttpClient.Redirect.NEVER)
        .build(),
) : McpToolProbe {

    override suspend fun list(server: RemoteMcpServer): McpToolListing? = withContext(Dispatchers.IO) {
        runCatching {
            val session = McpHttpSession(server, http, timeoutMs)
            try {
                session.catalog()
            } finally {
                session.close()
            }
        }.getOrNull()
    }
}

/**
 * Caches probe results for [ttlMs] so the diagnostics and tools screens can load repeatedly
 * without starting a session against every server each time. Servers are probed in parallel and a
 * failure is isolated to its own entry.
 */
class McpToolCatalog(
    private val probe: McpToolProbe = HttpMcpToolProbe(),
    private val ttlMs: Long = 60_000,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private data class Entry(val key: String, val at: Long, val listing: McpToolListing?)

    private val entries = mutableMapOf<String, Entry>()

    /** Enabled servers only. A missing id means the probe failed or the server is disabled. */
    suspend fun listings(servers: List<RemoteMcpServer>): Map<String, McpToolListing> = coroutineScope {
        val probed = servers.filter { it.enabled }.map { server ->
            async(Dispatchers.IO) { server.id to resolve(server) }
        }.awaitAll()
        probed.mapNotNull { (id, listing) -> listing?.let { id to it } }.toMap()
    }

    /** Called after a save so a changed URL or token is read on the next request. */
    fun invalidate() {
        synchronized(this) { entries.clear() }
    }

    private suspend fun resolve(server: RemoteMcpServer): McpToolListing? {
        val key = keyOf(server)
        synchronized(this) { entries[server.id] }
            ?.takeIf { it.key == key && now() - it.at < ttlMs }
            ?.let { return it.listing }
        // runCatching keeps one broken server from failing the whole batch.
        val listing = runCatching { probe.list(server) }.getOrNull()
        synchronized(this) { entries[server.id] = Entry(key, now(), listing) }
        return listing
    }

    /** The token's hash participates so a changed token re-probes without ever storing the token. */
    private fun keyOf(server: RemoteMcpServer): String =
        "${server.url}|${server.token?.hashCode() ?: 0}"
}

/** One streamable-HTTP MCP session. All calls block; the caller runs them on Dispatchers.IO. */
private class McpHttpSession(
    private val server: RemoteMcpServer,
    private val http: HttpClient,
    private val timeoutMs: Long,
) {
    private var sessionId: String? = null
    private var negotiated: String = PROTOCOL_VERSION
    private var nextId = 0

    fun catalog(): McpToolListing {
        val init = request("initialize", initializeParams(), nextId++)
        negotiated = ((init?.get("result") as? JsonObject)?.get("protocolVersion") as? JsonPrimitive)
            ?.contentOrNull
            ?.takeIf { it.isNotBlank() }
            ?: PROTOCOL_VERSION
        request("notifications/initialized", buildJsonObject { }, null)
        val reply = request("tools/list", buildJsonObject { }, nextId++)
        val tools = (reply?.get("result") as? JsonObject)?.get("tools") as? JsonArray ?: JsonArray(emptyList())
        val names = tools.mapNotNull { entry ->
            ((entry as? JsonObject)?.get("name") as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        }
        return McpToolListing(names = names.take(MAX_TOOL_NAMES), total = names.size)
    }

    fun close() {
        val id = sessionId ?: return
        runCatching {
            val builder = HttpRequest.newBuilder(URI.create(server.url))
                .timeout(Duration.ofMillis(timeoutMs))
                .header("mcp-session-id", id)
                .DELETE()
            server.token?.let { builder.header("authorization", "Bearer $it") }
            http.send(builder.build(), HttpResponse.BodyHandlers.discarding())
        }
    }

    private fun request(method: String, params: JsonObject, id: Int?): JsonObject? {
        val payload = buildJsonObject {
            put("jsonrpc", "2.0")
            if (id != null) put("id", id)
            put("method", method)
            put("params", params)
        }
        val builder = HttpRequest.newBuilder(URI.create(server.url))
            .timeout(Duration.ofMillis(timeoutMs))
            .header("content-type", "application/json")
            .header("accept", "application/json, text/event-stream")
            .header("mcp-protocol-version", negotiated)
            .POST(HttpRequest.BodyPublishers.ofString(payload.toString()))
        sessionId?.let { builder.header("mcp-session-id", it) }
        server.token?.let { builder.header("authorization", "Bearer $it") }
        val response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString())
        if (response.statusCode() !in 200..299) {
            error("MCP HTTP ${response.statusCode()}")
        }
        sessionId = response.headers().firstValue("mcp-session-id").orElse(sessionId)
        if (id == null || response.body().isBlank()) return null
        return findReply(response.body(), response.headers().firstValue("content-type").orElse(""), id)
    }

    private fun findReply(body: String, contentType: String, id: Int): JsonObject {
        val payloads = if (contentType.contains("text/event-stream") || body.trimStart().startsWith("data:")) {
            body.lineSequence()
                .filter { it.startsWith("data:") }
                .map { it.removePrefix("data:").trimStart() }
                .toList()
        } else {
            listOf(body)
        }
        for (payload in payloads) {
            val reply = runCatching { JudeJson.parseToJsonElement(payload) as? JsonObject }.getOrNull()
                ?: continue
            if ((reply["id"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull() == id) return reply
        }
        error("MCP reply $id was missing")
    }

    private fun initializeParams(): JsonObject = buildJsonObject {
        put("protocolVersion", PROTOCOL_VERSION)
        put("capabilities", buildJsonObject { })
        put(
            "clientInfo",
            buildJsonObject {
                put("name", CLIENT_NAME)
                put("version", "1")
            },
        )
    }

    private companion object {
        const val CLIENT_NAME = "jude-diagnostics"
        const val PROTOCOL_VERSION = "2025-06-18"
        const val MAX_TOOL_NAMES = 50
    }
}
