package dev.jude.server

import dev.jude.contracts.JudeJson
import dev.jude.contracts.McpServerCreate
import dev.jude.contracts.McpServerDto
import dev.jude.contracts.McpServerUpdate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.UUID

/**
 * One MCP server the user added from the phone. [token] is persisted in the backend home and is
 * only rendered into the generated workspace config; [toString] deliberately redacts it so an
 * accidental log line cannot leak it.
 */
@Serializable
data class RemoteMcpServer(
    val id: String,
    val name: String,
    val url: String,
    val token: String? = null,
    val enabled: Boolean = true,
) {
    override fun toString(): String =
        "RemoteMcpServer(id=$id, name=$name, url=$url, enabled=$enabled, hasToken=${token != null})"
}

@Serializable
private data class McpFile(val servers: List<RemoteMcpServer> = emptyList())

/** The stored list, read and written by both the route service and the workspace renderer. */
internal object McpStore {
    const val MAX_SERVERS = 20

    private val pretty = Json {
        prettyPrint = true
        prettyPrintIndent = "  "
    }

    fun read(file: Path, log: Logger): List<RemoteMcpServer> {
        if (!Files.isRegularFile(file)) return emptyList()
        return runCatching {
            JudeJson.decodeFromString<McpFile>(Files.readString(file))
        }.onFailure { err ->
            // The message can quote the JSON around the failure, which may contain a token.
            log.warn("ignoring unreadable MCP server file {} ({})", file, err::class.simpleName)
        }.getOrNull()
            ?.servers
            .orEmpty()
            .filter { it.id.isNotBlank() && it.name.isNotBlank() && it.url.isNotBlank() }
            .take(MAX_SERVERS)
    }

    fun write(file: Path, servers: List<RemoteMcpServer>, log: Logger) {
        atomicWrite(file, pretty.encodeToString(McpFile.serializer(), McpFile(servers)) + "\n")
        restrictToOwner(file)
        log.info("saved {} MCP servers to {}", servers.size, file)
    }
}

/** The outcome of validating and probing an add/update, mapped to one HTTP status by the route. */
sealed interface McpSaveResult {
    data class Saved(val server: RemoteMcpServer) : McpSaveResult
    data class Invalid(val message: String) : McpSaveResult
    data class Duplicate(val message: String) : McpSaveResult
    data class Unreachable(val message: String) : McpSaveResult
    data object NotFound : McpSaveResult
}

/**
 * A reachability check before saving. Null means the URL answered; a short reason is returned when
 * it did not. Any HTTP response below 500 counts as reachable, because an MCP endpoint commonly
 * answers a plain GET with 401, 403, 405, or 406 and still works.
 */
interface McpProbe {
    suspend fun check(url: String, token: String?): String?
}

internal class HttpMcpProbe(
    private val timeoutMs: Long = 4_000,
    private val http: HttpClient = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(3))
        // A redirect is still a reachable endpoint; following it could forward the bearer token
        // to a host the user did not name.
        .followRedirects(HttpClient.Redirect.NEVER)
        .build(),
) : McpProbe {
    override suspend fun check(url: String, token: String?): String? = withContext(Dispatchers.IO) {
        val builder = HttpRequest.newBuilder(URI.create(url))
            .timeout(Duration.ofMillis(timeoutMs))
            .header("Accept", "application/json, text/event-stream")
            .GET()
        if (token != null) builder.header("Authorization", "Bearer $token")
        try {
            val status = http.send(builder.build(), HttpResponse.BodyHandlers.discarding()).statusCode()
            if (status >= 500) "the server answered HTTP $status" else null
        } catch (
            // Probing a user-supplied URL fails through any layer; the message is the result.
            @Suppress("TooGenericExceptionCaught") err: Exception,
        ) {
            (err.message ?: "the server did not answer").take(200)
        }
    }
}

/**
 * The user's remote MCP servers.
 *
 * The list lives in the backend home (`mcp.json`), not in the repository, and the file is
 * restricted to the owner like the pairing code because it may hold bearer tokens. Every mutation
 * regenerates the workspace config through [onChange], so an enabled server is in the next session
 * and an explicit restart can load it into the running one.
 */
class McpServers(
    private val file: Path,
    private val probe: McpProbe = HttpMcpProbe(),
    private val onChange: () -> Unit = {},
    private val log: Logger = LoggerFactory.getLogger(McpServers::class.java),
    private val toolCatalog: McpToolCatalog = McpToolCatalog(),
) {
    fun list(): List<RemoteMcpServer> = McpStore.read(file, log)

    /** Tool names for the enabled servers, cached briefly by [McpToolCatalog]. */
    suspend fun toolListings(servers: List<RemoteMcpServer> = list()): Map<String, McpToolListing> =
        toolCatalog.listings(servers)

    /** A restart can change which servers are reachable, so the next read probes fresh. */
    fun invalidateToolCache() {
        toolCatalog.invalidate()
    }

    suspend fun add(request: McpServerCreate): McpSaveResult {
        val name = cleanName(request.name)
        nameProblem(name)?.let { return McpSaveResult.Invalid(it) }
        val url = request.url.trim()
        urlProblem(url)?.let { return McpSaveResult.Invalid(it) }
        val token = request.token?.trim()?.takeIf { it.isNotEmpty() }
        tokenProblem(token)?.let { return McpSaveResult.Invalid(it) }

        // Refuse a duplicate or a full list before spending a probe timeout.
        synchronized(this) {
            checkName(McpStore.read(file, log), name, id = null)?.let { return it }
        }
        val unreachable = probe.check(url, token)
        if (unreachable != null) {
            log.info("MCP server {} at {} is not reachable: {}", name, url, unreachable)
            return McpSaveResult.Unreachable("could not reach $url: $unreachable")
        }

        val server = RemoteMcpServer(
            id = UUID.randomUUID().toString(),
            name = name,
            url = url,
            token = token,
            enabled = request.enabled,
        )
        synchronized(this) {
            val current = McpStore.read(file, log)
            checkName(current, name, id = null)?.let { return it }
            McpStore.write(file, current + server, log)
        }
        onChange()
        toolCatalog.invalidate()
        log.info("added MCP server id={} name={} url={} token={}", server.id, name, url, token != null)
        return McpSaveResult.Saved(server)
    }

    // Validation is a funnel: every failed check returns its own result before anything is written.
    @Suppress("ReturnCount")
    suspend fun update(id: String, request: McpServerUpdate): McpSaveResult {
        val current = synchronized(this) { McpStore.read(file, log).firstOrNull { it.id == id } }
            ?: return McpSaveResult.NotFound

        val name = request.name?.let(::cleanName) ?: current.name
        nameProblem(name)?.let { return McpSaveResult.Invalid(it) }
        val url = request.url?.trim() ?: current.url
        urlProblem(url)?.let { return McpSaveResult.Invalid(it) }
        // A blank token is the phone's way of saying "keep the saved one": it never has the token.
        val token = request.token?.trim()?.takeIf { it.isNotEmpty() } ?: current.token
        tokenProblem(token)?.let { return McpSaveResult.Invalid(it) }

        synchronized(this) {
            checkName(McpStore.read(file, log), name, id = id)?.let { return it }
        }
        if (url != current.url || token != current.token) {
            val unreachable = probe.check(url, token)
            if (unreachable != null) {
                log.info("MCP server {} at {} is not reachable: {}", name, url, unreachable)
                return McpSaveResult.Unreachable("could not reach $url: $unreachable")
            }
        }

        val updated = current.copy(
            name = name,
            url = url,
            token = token,
            enabled = request.enabled ?: current.enabled,
        )
        synchronized(this) {
            val servers = McpStore.read(file, log)
            val index = servers.indexOfFirst { it.id == id }
            if (index < 0) return McpSaveResult.NotFound
            checkName(servers, name, id = id)?.let { return it }
            McpStore.write(file, servers.toMutableList().also { it[index] = updated }, log)
        }
        onChange()
        toolCatalog.invalidate()
        log.info(
            "updated MCP server id={} name={} url={} enabled={} token={}",
            updated.id,
            updated.name,
            updated.url,
            updated.enabled,
            updated.token != null,
        )
        return McpSaveResult.Saved(updated)
    }

    fun delete(id: String): Boolean {
        synchronized(this) {
            val servers = McpStore.read(file, log)
            if (servers.none { it.id == id }) return false
            McpStore.write(file, servers.filterNot { it.id == id }, log)
        }
        onChange()
        toolCatalog.invalidate()
        log.info("deleted MCP server id={}", id)
        return true
    }

    /** Duplicate, reserved-name, and capacity rules, shared by add and update. */
    private fun checkName(servers: List<RemoteMcpServer>, name: String, id: String?): McpSaveResult? {
        val key = mcpNameKey(name)
        if (key in RESERVED_NAMES) {
            return McpSaveResult.Invalid("\"$name\" is reserved by a built-in MCP server")
        }
        if (servers.any { it.id != id && mcpNameKey(it.name) == key }) {
            return McpSaveResult.Duplicate("a server named \"$name\" already exists")
        }
        if (servers.size >= McpStore.MAX_SERVERS && servers.none { it.id == id }) {
            return McpSaveResult.Invalid("at most ${McpStore.MAX_SERVERS} MCP servers can be configured")
        }
        return null
    }

    private fun nameProblem(name: String): String? = when {
        name.isEmpty() -> "name is required"
        name.length > MAX_NAME_CHARS -> "name can be at most $MAX_NAME_CHARS characters"
        else -> null
    }

    private fun urlProblem(url: String): String? {
        val uri = runCatching { URI(url) }.getOrNull()
            ?: return "url must be an absolute http or https URL"
        if (uri.scheme?.lowercase() !in setOf("http", "https")) {
            return "url must be an absolute http or https URL"
        }
        if (uri.host.isNullOrBlank()) return "url must include a host"
        if (url.any { it.isWhitespace() }) return "url must not contain spaces"
        return null
    }

    private fun tokenProblem(token: String?): String? =
        if (token != null && token.length > MAX_TOKEN_CHARS) {
            "token can be at most $MAX_TOKEN_CHARS characters"
        } else {
            null
        }

    private fun cleanName(raw: String): String = raw.trim().replace(Regex("\\s+"), " ")

    companion object {
        const val MAX_NAME_CHARS = 64
        const val MAX_TOKEN_CHARS = 8_192

        /** Names the generated template already owns, so a user server cannot shadow them. */
        private val RESERVED_NAMES =
            setOf("phone", "feedback", "browse", "google-workspace", "google_workspace")
    }
}

/**
 * OpenCode normalizes a server name for tool ids by replacing everything outside letters, digits,
 * `_`, and `-`. Uniqueness uses the same shape, so "Home Assistant" and "home assistant" cannot
 * become the same server.
 */
internal fun mcpNameKey(name: String): String =
    name.trim().lowercase(java.util.Locale.ROOT).replace(Regex("[^a-z0-9_-]"), "_")

internal fun RemoteMcpServer.toDto(
    connected: Boolean,
    toolCount: Int,
    toolNames: List<String> = emptyList(),
    toolsKnown: Boolean = toolCount > 0,
): McpServerDto = McpServerDto(
    id = id,
    name = name,
    url = url,
    enabled = enabled,
    hasToken = token != null,
    connected = connected,
    toolCount = toolCount,
    toolNames = toolNames,
    toolsKnown = toolsKnown,
)
