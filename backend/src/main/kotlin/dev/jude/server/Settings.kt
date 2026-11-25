package dev.jude.server

import dev.jude.contracts.AssistantSettings
import dev.jude.contracts.JudeJson
import dev.jude.contracts.ModelSelection
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

/** OpenCode is not up yet, so the model catalog cannot be validated or listed. */
class OpenCodeUnavailable(message: String) : Exception(message)

/**
 * The two assistant knobs the phone may change at runtime.
 *
 * The model override lives in `config/settings.json` and is applied to each session before its
 * next prompt, so a change takes effect on the next turn without restarting the backend. The step
 * limit is an agent property that only exists in `config/workspace/opencode.json`; OpenCode watches
 * that file and applies the new value to new sessions.
 */
class AssistantSettingsService(
    private val config: ServerConfig,
    private val bridge: OcGateway,
    private val settingsFile: Path = config.configFile.parent.resolve("settings.json"),
    private val log: Logger = LoggerFactory.getLogger(AssistantSettingsService::class.java),
) {
    companion object {
        const val MIN_STEPS = 1
        const val MAX_STEPS = 50

        private val pretty = Json {
            prettyPrint = true
            prettyPrintIndent = "  "
        }
    }

    private val file: Path = settingsFile.toAbsolutePath().normalize()
    private val workspaceConfig: Path = config.workspace.resolve("opencode.json")

    @Volatile
    private var selectedModel: ModelSelection? = readModel(file)

    /** Read by the chat route before every prompt. */
    fun model(): ModelSelection? = selectedModel

    suspend fun current(): AssistantSettings {
        val models = bridge.models()
            ?: throw OpenCodeUnavailable("OpenCode model list is unavailable")
        val agent = bridge.agent(config.agent)
        return AssistantSettings(
            model = selectedModel,
            effectiveModel = selectedModel ?: agent?.model,
            steps = agent?.steps,
            models = models,
        )
    }

    /**
     * Stores a validated model override. OpenCode itself accepts unknown model refs and only fails
     * later at prompt time, so the catalog check here is what turns a typo into a clear 400.
     */
    suspend fun setModel(selection: ModelSelection?): AssistantSettings {
        if (selection != null) {
            val models = bridge.models()
                ?: throw OpenCodeUnavailable("OpenCode model list is unavailable")
            val match = models.firstOrNull {
                it.providerID == selection.providerID && it.id == selection.id
            } ?: throw IllegalArgumentException(
                "unknown model: ${selection.providerID}/${selection.id}",
            )
            log.info("assistant model set to {}/{} ({})", match.providerID, match.id, match.name)
        } else {
            log.info("assistant model override cleared; the agent model applies")
        }
        writeModel(selection)
        selectedModel = selection
        return current()
    }

    suspend fun setSteps(steps: Int): AssistantSettings {
        require(steps in MIN_STEPS..MAX_STEPS) {
            "steps must be between $MIN_STEPS and $MAX_STEPS"
        }
        writeAgentSteps(steps)
        log.info("assistant step limit set to {}", steps)
        // Report the value just written even if OpenCode's catalog has not reloaded it yet.
        return current().copy(steps = steps)
    }

    // ----------------------------------------------------------------- config

    private fun writeModel(selection: ModelSelection?) {
        val root = readJsonObject(file) ?: JsonObject(emptyMap())
        val updated = if (selection == null) {
            JsonObject(root - "model")
        } else {
            val model = kotlinx.serialization.json.buildJsonObject {
                put("providerID", JsonPrimitive(selection.providerID))
                put("id", JsonPrimitive(selection.id))
                selection.variant?.takeIf { it.isNotBlank() }?.let { put("variant", JsonPrimitive(it)) }
            }
            JsonObject(root + ("model" to model))
        }
        atomicWrite(file, pretty.encodeToString(JsonObject.serializer(), updated) + "\n")
    }

    private fun writeAgentSteps(steps: Int) {
        if (!Files.isRegularFile(workspaceConfig)) {
            throw IllegalStateException("workspace config not found: $workspaceConfig")
        }
        val root = readJsonObject(workspaceConfig)
            ?: throw IllegalStateException("workspace config is not valid JSON: $workspaceConfig")
        val rawAgents = root["agents"]
        if (rawAgents != null && rawAgents !is JsonObject) {
            throw IllegalStateException("workspace config has a non-object agents field")
        }
        val agents = rawAgents as? JsonObject ?: JsonObject(emptyMap())
        val rawAgent = agents[config.agent]
        if (rawAgent != null && rawAgent !is JsonObject) {
            throw IllegalStateException("agent ${config.agent} is not an object in the workspace config")
        }
        val agent = rawAgent as? JsonObject ?: JsonObject(emptyMap())
        val updatedAgent = JsonObject(agent + ("steps" to JsonPrimitive(steps)))
        val updatedAgents = JsonObject(agents + (config.agent to updatedAgent))
        val updatedRoot = JsonObject(root + ("agents" to updatedAgents))
        atomicWrite(
            workspaceConfig,
            pretty.encodeToString(JsonObject.serializer(), updatedRoot) + "\n",
        )
    }

    /** Missing or malformed settings are simply "no override"; they must never block startup. */
    private fun readModel(path: Path): ModelSelection? {
        val root = readJsonObject(path) ?: return null
        return modelSelection(root["model"] as? JsonObject)
    }

    private fun readJsonObject(path: Path): JsonObject? {
        if (!Files.isRegularFile(path)) return null
        return runCatching {
            JudeJson.decodeFromString<JsonObject>(Files.readString(path))
        }.onFailure {
            log.warn("ignoring unreadable config {}: {}", path, it.message)
        }.getOrNull()
    }
}

/**
 * Writes beside the target and renames over it, so a crash leaves the old file intact instead of
 * a half-written config. A filesystem without atomic rename still gets the replacement.
 */
internal fun atomicWrite(path: Path, text: String) {
    val parent = path.parent ?: Paths.get(".").toAbsolutePath()
    Files.createDirectories(parent)
    val temp = Files.createTempFile(parent, path.fileName.toString(), ".tmp")
    try {
        Files.writeString(
            temp,
            text,
            Charsets.UTF_8,
            StandardOpenOption.TRUNCATE_EXISTING,
            StandardOpenOption.WRITE,
        )
        var last: java.io.IOException? = null
        for (attempt in 0 until 3) {
            try {
                try {
                    Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                } catch (_: AtomicMoveNotSupportedException) {
                    Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING)
                }
                return
            } catch (retry: java.io.IOException) {
                // Windows can briefly hold the target while OpenCode's watcher reads it.
                last = retry
                if (attempt < 2) Thread.sleep(50)
            }
        }
        throw last ?: java.io.IOException("could not replace $path")
    } finally {
        Files.deleteIfExists(temp)
    }
}
