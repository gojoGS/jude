package dev.jude.server

import dev.jude.contracts.JudeJson
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import org.slf4j.Logger
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.time.Instant
import java.util.UUID

/**
 * The agent workspace and its generated `opencode.json`.
 *
 * The template ships with the backend; per-user settings (the step limit) are merged in at startup
 * and whenever they change. A session therefore always opens against a workspace that exists and a
 * config that matches the current settings, which the old checkout-relative workspace could not
 * promise after a rename.
 */
object Workspace {
    private const val TEMPLATE = "/agent/opencode.json"
    private const val MARKER = ".jude-workspace"

    /** The template's own MCP servers; a user entry may never shadow one of these. */
    private val BUILT_IN_SERVERS = setOf("phone", "feedback", "browse")

    private val pretty = Json {
        prettyPrint = true
        prettyPrintIndent = "  "
    }

    /** Creates the workspace, its marker and the generated agent config. */
    fun prepare(config: ServerConfig, log: Logger) {
        val requested = config.workspace
        val workspace = try {
            Files.createDirectories(requested)
            requested.toRealPath()
        } catch (
            // The workspace path fails through filesystem permissions and path resolution.
            @Suppress("TooGenericExceptionCaught") err: Exception,
        ) {
            throw IllegalStateException("workspace unavailable at $requested: ${err.message}", err)
        }
        try {
            val marker = markerId(workspace, log)
            writeConfig(config, workspace, log)
            log.info("workspace ready at {} (marker id {})", workspace, marker)
        } catch (
            // Marker and config writing span IO, JSON, and resource loading.
            @Suppress("TooGenericExceptionCaught") err: Exception,
        ) {
            throw IllegalStateException("workspace unavailable at $workspace: ${err.message}", err)
        }
    }

    /** Regenerates the agent config after a settings change. */
    fun write(config: ServerConfig, log: Logger) {
        val workspace = try {
            config.workspace.toRealPath()
        } catch (
            // Resolving the workspace fails through filesystem permissions and path resolution.
            @Suppress("TooGenericExceptionCaught") err: Exception,
        ) {
            throw IllegalStateException("workspace unavailable at ${config.workspace}: ${err.message}", err)
        }
        writeConfig(config, workspace, log)
    }

    /**
     * Pure merge used by startup and tests: the template stays authoritative, and only a numeric
     * `steps` from settings overrides the agent's step limit. The model is deliberately not written
     * here; it is applied per session by `switchModel`.
     *
     * Enabled remote MCP servers are added under `mcp.servers`, beside the built-in `phone` and
     * `feedback` entries, which are never replaced. Disabled servers are omitted so OpenCode does
     * not connect to them at all. The built-in `browse` server is toggled with `disabled`, not
     * removed, so a deployment without a browser can keep the template intact.
     */
    fun render(
        template: JsonObject,
        agent: String,
        settings: JsonObject,
        mcpServers: List<RemoteMcpServer> = emptyList(),
        browse: Boolean = true,
    ): JsonObject {
        val withSteps = renderSteps(template, agent, settings)
        val withMcp = renderMcpServers(withSteps, mcpServers)
        return renderBrowse(withMcp, browse)
    }

    private fun renderBrowse(template: JsonObject, enabled: Boolean): JsonObject {
        val mcp = template["mcp"] as? JsonObject ?: return template
        val servers = mcp["servers"] as? JsonObject ?: return template
        val server = servers["browse"] as? JsonObject ?: return template
        val updated = JsonObject(server + ("disabled" to JsonPrimitive(!enabled)))
        return JsonObject(
            template + ("mcp" to JsonObject(mcp + ("servers" to JsonObject(servers + ("browse" to updated))))),
        )
    }

    private fun renderSteps(template: JsonObject, agent: String, settings: JsonObject): JsonObject {
        val steps = (settings["steps"] as? JsonPrimitive)?.intOrNull ?: return template
        val agents = template["agents"] as? JsonObject ?: JsonObject(emptyMap())
        val existing = agents[agent] as? JsonObject ?: JsonObject(emptyMap())
        val updatedAgent = JsonObject(existing + ("steps" to JsonPrimitive(steps)))
        return JsonObject(template + ("agents" to JsonObject(agents + (agent to updatedAgent))))
    }

    private fun renderMcpServers(template: JsonObject, servers: List<RemoteMcpServer>): JsonObject {
        val enabled = servers.filter { it.enabled }
        if (enabled.isEmpty()) return template
        val mcp = template["mcp"] as? JsonObject ?: JsonObject(emptyMap())
        val builtIn = mcp["servers"] as? JsonObject ?: JsonObject(emptyMap())
        val added = buildMap {
            for (server in enabled) {
                if (mcpNameKey(server.name) in BUILT_IN_SERVERS) continue
                put(server.name, remoteServerConfig(server))
            }
        }
        if (added.isEmpty()) return template
        // The template's own entries win, so a hand-edited storage file cannot shadow a built-in.
        val merged = JsonObject(added + builtIn)
        return JsonObject(template + ("mcp" to JsonObject(mcp + ("servers" to merged))))
    }

    private fun remoteServerConfig(server: RemoteMcpServer): JsonObject = buildJsonObject {
        put("type", "remote")
        put("url", server.url)
        val token = server.token
        if (token != null) {
            put("oauth", false)
            put(
                "headers",
                buildJsonObject { put("Authorization", "Bearer $token") },
            )
        }
    }

    /** The checked-in template; a missing or malformed resource is a startup error. */
    internal fun template(): JsonObject {
        val stream = Workspace::class.java.getResourceAsStream(TEMPLATE)
            ?: error("agent template missing from the backend jar: $TEMPLATE")
        return stream.use { input ->
            runCatching {
                JudeJson.decodeFromString<JsonObject>(input.bufferedReader().readText())
            }.getOrElse { err ->
                throw IllegalStateException("agent template is not valid JSON: $TEMPLATE: ${err.message}", err)
            }
        }
    }

    private fun writeConfig(config: ServerConfig, workspace: Path, log: Logger) {
        val settings = readSettings(config.settingsFile, log)
        val servers = McpStore.read(config.mcpFile, log)
        val merged = render(template(), config.agent, settings, servers, config.browse)
        val target = workspace.resolve("opencode.json")
        atomicReplace(
            target,
            pretty.encodeToString(JsonObject.serializer(), merged) + "\n",
        )
        // The generated config carries MCP bearer tokens; keep it as private as the pairing file.
        restrictToOwner(target)
    }

    /** Reads the marker id, creating the marker when it is missing or unreadable. */
    private fun markerId(workspace: Path, log: Logger): String {
        val path = workspace.resolve(MARKER)
        if (Files.isRegularFile(path)) {
            val existing = runCatching {
                (JudeJson.decodeFromString<JsonObject>(Files.readString(path))["id"] as? JsonPrimitive)?.content
            }.getOrNull()?.takeIf { it.isNotBlank() }
            if (existing != null) return existing
            log.warn("workspace marker {} is unreadable; replacing it", path)
        }
        val id = UUID.randomUUID().toString()
        val marker = buildJsonObject {
            put("id", id)
            put("createdAt", Instant.now().toString())
        }
        atomicReplace(path, pretty.encodeToString(JsonObject.serializer(), marker) + "\n")
        return id
    }

    /** Missing or malformed settings are simply "no overrides"; they never block startup. */
    private fun readSettings(path: Path, log: Logger): JsonObject {
        if (!Files.isRegularFile(path)) return JsonObject(emptyMap())
        return runCatching {
            JudeJson.decodeFromString<JsonObject>(Files.readString(path))
        }.onFailure {
            log.warn("ignoring unreadable settings {}: {}", path, it.message)
        }.getOrElse { JsonObject(emptyMap()) }
    }

    /**
     * Writes beside the target and renames over it, so a crash leaves the previous config intact
     * instead of a half-written one. A filesystem without atomic rename still gets the replacement.
     */
    private fun atomicReplace(target: Path, text: String) {
        val temp = target.resolveSibling(target.fileName.toString() + ".tmp")
        Files.writeString(
            temp,
            text,
            Charsets.UTF_8,
            StandardOpenOption.CREATE,
            StandardOpenOption.TRUNCATE_EXISTING,
            StandardOpenOption.WRITE,
        )
        try {
            try {
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (
            // Deleting the temp file must happen before any write failure escapes.
            @Suppress("TooGenericExceptionCaught") err: Exception,
        ) {
            runCatching { Files.deleteIfExists(temp) }
            throw err
        }
    }
}
