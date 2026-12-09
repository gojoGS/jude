package dev.jude.server

import dev.jude.contracts.AssistantSettings
import dev.jude.contracts.BackupSettings
import dev.jude.contracts.JudeJson
import dev.jude.contracts.ModelSelection
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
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
 * The assistant knobs the phone may change at runtime: model, step limit, and standing
 * instructions.
 *
 * All live in the runtime home's `settings.json`. The model override is applied to each session
 * before its next prompt, so a change takes effect on the next turn without restarting the
 * backend. The step limit is rendered into the generated workspace `opencode.json`, which OpenCode
 * watches, so new sessions pick it up the same way. Instructions are read before every prompt.
 */
class AssistantSettingsService(
    private val config: ServerConfig,
    private val bridge: OcGateway,
    private val settingsFile: Path = config.settingsFile,
    private val log: Logger = LoggerFactory.getLogger(AssistantSettingsService::class.java),
) {
    companion object {
        const val MIN_STEPS = 1
        const val MAX_STEPS = 60

        private val pretty = Json {
            prettyPrint = true
            prettyPrintIndent = "  "
        }
    }

    private val file: Path = settingsFile.toAbsolutePath().normalize()

    @Volatile
    private var selectedModel: ModelSelection? = readModel(file)

    /** Read by the chat route before every prompt. */
    fun model(): ModelSelection? = selectedModel

    @Volatile
    private var savedInstructions: String = readInstructions(file)

    /** Read by the chat route before every prompt; empty adds no block. */
    fun instructions(): String = savedInstructions

    /** The saved step limit; null when the agent's own default applies. */
    fun steps(): Int? = readSteps()

    /** Rejects an imported settings block before any database row is touched. */
    fun validateBackup(settings: BackupSettings) {
        val steps = settings.steps
        if (steps != null) {
            require(steps in MIN_STEPS..MAX_STEPS) {
                "steps must be between $MIN_STEPS and $MAX_STEPS"
            }
        }
        require(sanitizeInstructions(settings.instructions).length <= MAX_INSTRUCTIONS_CHARS) {
            "instructions must be at most $MAX_INSTRUCTIONS_CHARS characters"
        }
    }

    /**
     * Writes an imported settings block. Replace clears every knob first; merge only fills one that
     * is currently empty, so a choice already on this laptop is never overwritten by an old backup.
     */
    fun applyBackup(settings: BackupSettings, replace: Boolean) {
        validateBackup(settings)
        val root = readJsonObject(file) ?: JsonObject(emptyMap())
        var updated = root
        var stepsWritten = false

        if (replace || selectedModel == null) {
            updated = withModel(updated, settings.model)
        }
        val currentSteps = readSteps()
        if (replace || currentSteps == null) {
            updated = withSteps(updated, settings.steps)
            // The generated agent config carries the step limit; rewrite it even when the key is
            // removed so a replaced backup cannot leave the old limit in place.
            stepsWritten = true
        }
        if (replace || savedInstructions.isEmpty()) {
            updated = withInstructions(updated, sanitizeInstructions(settings.instructions))
        }
        if (updated == root) return

        atomicWrite(file, pretty.encodeToString(JsonObject.serializer(), updated) + "\n")
        selectedModel = readModel(file)
        savedInstructions = readInstructions(file)
        // The generated agent config carries the step limit; instructions and model apply per turn.
        if (stepsWritten) Workspace.write(config, log)
        log.info(
            "assistant settings restored (model={}, steps={}, instructions={} chars)",
            selectedModel != null,
            readSteps() != null,
            savedInstructions.length,
        )
    }

    suspend fun current(): AssistantSettings {
        val models = bridge.models()
            ?: throw OpenCodeUnavailable("OpenCode model list is unavailable")
        val agent = bridge.agent(config.agent)
        return AssistantSettings(
            model = selectedModel,
            effectiveModel = selectedModel ?: agent?.model,
            // The saved value wins even if OpenCode has not reloaded the generated config yet.
            steps = readSteps() ?: agent?.steps,
            instructions = savedInstructions,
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

    /** Stores plain-text preferences; an empty value clears them and adds no prompt block. */
    suspend fun setInstructions(text: String): AssistantSettings {
        val sanitized = sanitizeInstructions(text)
        require(sanitized.length <= MAX_INSTRUCTIONS_CHARS) {
            "instructions must be at most $MAX_INSTRUCTIONS_CHARS characters"
        }
        writeInstructions(sanitized)
        savedInstructions = sanitized
        log.info(
            "assistant instructions {}/{} characters",
            sanitized.length,
            MAX_INSTRUCTIONS_CHARS,
        )
        return current()
    }

    // ----------------------------------------------------------------- config

    private fun withModel(root: JsonObject, selection: ModelSelection?): JsonObject =
        if (selection == null) {
            JsonObject(root - "model")
        } else {
            val model = kotlinx.serialization.json.buildJsonObject {
                put("providerID", JsonPrimitive(selection.providerID))
                put("id", JsonPrimitive(selection.id))
                selection.variant?.takeIf { it.isNotBlank() }?.let { put("variant", JsonPrimitive(it)) }
            }
            JsonObject(root + ("model" to model))
        }

    private fun withSteps(root: JsonObject, steps: Int?): JsonObject =
        if (steps == null) JsonObject(root - "steps") else JsonObject(root + ("steps" to JsonPrimitive(steps)))

    private fun withInstructions(root: JsonObject, instructions: String): JsonObject =
        if (instructions.isEmpty()) {
            JsonObject(root - "instructions")
        } else {
            JsonObject(root + ("instructions" to JsonPrimitive(instructions)))
        }

    private fun writeModel(selection: ModelSelection?) {
        val root = readJsonObject(file) ?: JsonObject(emptyMap())
        val updated = withModel(root, selection)
        atomicWrite(file, pretty.encodeToString(JsonObject.serializer(), updated) + "\n")
    }

    private fun writeAgentSteps(steps: Int) {
        val root = readJsonObject(file) ?: JsonObject(emptyMap())
        val updated = JsonObject(root + ("steps" to JsonPrimitive(steps)))
        atomicWrite(file, pretty.encodeToString(JsonObject.serializer(), updated) + "\n")
        Workspace.write(config, log)
    }

    private fun writeInstructions(instructions: String) {
        val root = readJsonObject(file) ?: JsonObject(emptyMap())
        val updated = withInstructions(root, instructions)
        atomicWrite(file, pretty.encodeToString(JsonObject.serializer(), updated) + "\n")
    }

    /** Missing or malformed settings are simply "no override"; they must never block startup. */
    private fun readModel(path: Path): ModelSelection? {
        val root = readJsonObject(path) ?: return null
        return modelSelection(root["model"] as? JsonObject)
    }

    private fun readSteps(): Int? {
        val root = readJsonObject(file) ?: return null
        return (root["steps"] as? JsonPrimitive)
            ?.intOrNull
            ?.takeIf { it in MIN_STEPS..MAX_STEPS }
    }

    private fun readInstructions(path: Path): String {
        val root = readJsonObject(path) ?: return ""
        val raw = (root["instructions"] as? JsonPrimitive)?.contentOrNull ?: return ""
        return sanitizeInstructions(raw).take(MAX_INSTRUCTIONS_CHARS)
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
