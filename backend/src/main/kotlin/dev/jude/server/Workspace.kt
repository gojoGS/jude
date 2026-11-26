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
        } catch (err: Exception) {
            throw IllegalStateException("workspace unavailable at $requested: ${err.message}", err)
        }
        try {
            val marker = markerId(workspace, log)
            writeConfig(config, workspace, log)
            log.info("workspace ready at {} (marker id {})", workspace, marker)
        } catch (err: Exception) {
            throw IllegalStateException("workspace unavailable at $workspace: ${err.message}", err)
        }
    }

    /** Regenerates the agent config after a settings change. */
    fun write(config: ServerConfig, log: Logger) {
        val workspace = try {
            config.workspace.toRealPath()
        } catch (err: Exception) {
            throw IllegalStateException("workspace unavailable at ${config.workspace}: ${err.message}", err)
        }
        writeConfig(config, workspace, log)
    }

    /**
     * Pure merge used by startup and tests: the template stays authoritative, and only a numeric
     * `steps` from settings overrides the agent's step limit. The model is deliberately not written
     * here; it is applied per session by `switchModel`.
     */
    fun render(template: JsonObject, agent: String, settings: JsonObject): JsonObject {
        val steps = (settings["steps"] as? JsonPrimitive)?.intOrNull ?: return template
        val agents = template["agents"] as? JsonObject ?: JsonObject(emptyMap())
        val existing = agents[agent] as? JsonObject ?: JsonObject(emptyMap())
        val updatedAgent = JsonObject(existing + ("steps" to JsonPrimitive(steps)))
        return JsonObject(template + ("agents" to JsonObject(agents + (agent to updatedAgent))))
    }

    /** The checked-in template; a missing or malformed resource is a startup error. */
    internal fun template(): JsonObject {
        val stream = Workspace::class.java.getResourceAsStream(TEMPLATE)
            ?: throw IllegalStateException("agent template missing from the backend jar: $TEMPLATE")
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
        val merged = render(template(), config.agent, settings)
        atomicReplace(
            workspace.resolve("opencode.json"),
            pretty.encodeToString(JsonObject.serializer(), merged) + "\n",
        )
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
        } catch (err: Exception) {
            runCatching { Files.deleteIfExists(temp) }
            throw err
        }
    }
}
