package dev.jude.server

import dev.jude.contracts.ModelOption
import dev.jude.contracts.ModelSelection
import dev.jude.contracts.UsageStats
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.io.IOException
import java.time.Duration
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class OcResponse(
    val ok: Boolean,
    val status: Int,
    val json: JsonObject?,
    val text: String,
)

/** The chat routes depend on this, so the agent runtime can be faked in tests. */
interface OcGateway {
    suspend fun waitForTools(timeoutMs: Long = 45_000): Boolean
    suspend fun createSession(): String?

    /**
     * Whether a stored session can still be prompted. Only an explicit 404 counts as gone; a
     * connection error or 5xx must never discard a good session.
     */
    suspend fun sessionAlive(sessionId: String): Boolean

    suspend fun prompt(sessionId: String, text: String, files: List<JsonObject>): OcResponse
    suspend fun interrupt(sessionId: String): OcResponse
    suspend fun sessionTitle(sessionId: String): String?

    /** Enabled chat models; null when OpenCode is not reachable or not ready. */
    suspend fun models(): List<ModelOption>?

    /** The configured agent's pinned model and step limit; null when it cannot be read. */
    suspend fun agent(name: String): AgentDetails?

    /** Applies a model to a live session so the next prompt uses it. */
    suspend fun switchModel(sessionId: String, model: ModelSelection): Boolean

    /** Sums cost and tokens of the assistant messages created at or after [sinceMs]. */
    suspend fun usage(sessionId: String, sinceMs: Long): UsageStats?

    /**
     * MCP server name -> connection state from the running agent; empty when the catalog is
     * unavailable. Best effort: the server manager falls back to "not connected", never an error.
     */
    suspend fun mcpServers(): Map<String, String> = emptyMap()

    /**
     * Restarts the agent so a changed MCP configuration is loaded. Default does nothing so a test
     * fake does not have to own a process.
     */
    fun restart() {}
}

/**
 * Owns the `opencode serve` child process: spawn, password, readiness and respawn. HTTP and streaming
 * live in [OpencodeApi]; every event is forwarded to [onEvent].
 */
class OpencodeBridge(
    private val config: ServerConfig,
    private val readiness: Readiness,
    private val scope: CoroutineScope,
    private val log: Logger = LoggerFactory.getLogger(OpencodeBridge::class.java),
) : OcGateway {
    private val password = AtomicReference<String?>(null)
    private val api = OpencodeApi(
        base = "http://127.0.0.1:${config.opencodePort}",
        password = { password.get() },
        requestTimeout = Duration.ofMillis(config.requestTimeoutMs),
        promptTimeout = Duration.ofMillis(config.turnIdleTimeoutMs),
    )

    @Volatile
    private var child: Process? = null

    @Volatile
    private var stopping = false

    /**
     * Bumped on every [start]. A stale supervisor or event loop belongs to an older generation and
     * must never touch the current one: retried starts used to leave their loops alive, so every
     * OpenCode event was delivered once per failed attempt and replies streamed N times over.
     */
    @Volatile
    private var generation = 0

    @Volatile
    private var eventsJob: Job? = null

    @Volatile
    private var restartJob: Job? = null

    /** Called for every OpenCode event. Set before [start]. */
    var onEvent: (suspend (type: String, data: JsonObject) -> Unit)? = null

    fun start() {
        stopping = false
        val gen = ++generation
        // A retried start replaces the previous attempt; its event stream must stop, not stack up.
        eventsJob?.cancel()
        restartJob?.cancel()
        val pass = UUID.randomUUID().toString()
        password.set(pass)
        val command = listOf(
            config.opencodeCommand,
            "serve",
            "--hostname",
            "127.0.0.1",
            "--port",
            config.opencodePort.toString(),
        )
        log.info("starting opencode serve on 127.0.0.1:{} (cwd={})", config.opencodePort, config.workspace)
        val process = try {
            ProcessBuilder(command)
                .directory(config.workspace.toFile())
                .redirectErrorStream(true)
                .apply {
                    environment()["OPENCODE_PASSWORD"] = pass
                    environment()["OPENCODE_SERVER_PASSWORD"] = pass
                }
                .start()
        } catch (err: IOException) {
            log.error("cannot start opencode: {}", err.message)
            readiness.opencode.set(false)
            scheduleRestart()
            return
        }

        child = process
        readiness.opencode.set(true)
        scope.launch(Dispatchers.IO) { pumpOutput(process) }
        eventsJob = scope.launch(Dispatchers.IO) { eventsLoop(gen) }
        scope.launch { waitForTools() }
        scope.launch {
            val code = withContext(Dispatchers.IO) { process.waitFor() }
            if (gen != generation) return@launch
            log.info("opencode exited code={}", code)
            readiness.opencode.set(false)
            readiness.tools.set(false)
            readiness.events.set(false)
            password.set(null)
            child = null
            scheduleRestart()
        }
    }

    fun stop() {
        stopping = true
        generation++
        eventsJob?.cancel()
        restartJob?.cancel()
        child?.let { process ->
            if (System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) {
                // A plain destroy leaves the Bun-based serve process holding the port.
                runCatching {
                    ProcessBuilder("taskkill", "/pid", process.pid().toString(), "/T", "/F")
                        .start()
                        .waitFor(5, TimeUnit.SECONDS)
                }
            } else {
                process.destroy()
            }
        }
    }

    private fun scheduleRestart() {
        if (stopping) return
        if (restartJob?.isActive == true) return
        restartJob = scope.launch {
            delay(2_000)
            if (!stopping) start()
        }
    }

    private suspend fun pumpOutput(process: Process) {
        runCatching {
            process.inputStream.bufferedReader().forEachLine { line ->
                if (line.isNotBlank()) log.info("[opencode] {}", line.trim())
                PASSWORD_LINE.find(line)?.let { password.set(it.groupValues[1]) }
            }
        }
    }

    override suspend fun waitForTools(timeoutMs: Long): Boolean {
        if (readiness.tools.get()) return true
        val started = System.currentTimeMillis()
        while (System.currentTimeMillis() - started < timeoutMs) {
            if (password.get() == null) {
                delay(500)
                continue
            }
            val servers = runCatching { api.servers() }.getOrDefault(emptyMap())
            if (servers["phone"] == "connected") {
                // Only the phone catalog is required: chat cannot act without it. Optional MCP
                // servers (a Google Workspace package speaking a newer protocol, a broken
                // feedback server) must never block every turn, so their state is logged, not waited
                // on.
                val degraded = OPTIONAL_MCP.filter { servers[it] != "connected" }
                readiness.tools.set(true)
                if (degraded.isEmpty()) {
                    log.info("MCP tools ready: phone, {}", OPTIONAL_MCP.joinToString(", "))
                } else {
                    log.warn(
                        "MCP tools ready: phone; optional not connected: {}",
                        degraded.joinToString(", ") { "$it=${servers[it] ?: "absent"}" },
                    )
                }
                return true
            }
            delay(500)
        }
        log.warn("MCP tools not ready after {}ms", timeoutMs)
        return readiness.tools.get()
    }

    override suspend fun createSession(): String? {
        val res = api.createSession(config.workspace.toString(), config.agent)
        val id = ((res.json?.get("data") as? JsonObject)?.get("id") as? kotlinx.serialization.json.JsonPrimitive)?.content
        if (!res.ok || id == null) {
            log.warn("session create failed status={} body={}", res.status, res.text.take(200))
            return null
        }
        return id
    }

    override suspend fun sessionAlive(sessionId: String): Boolean = api.session(sessionId).status != 404

    override suspend fun prompt(sessionId: String, text: String, files: List<JsonObject>): OcResponse =
        api.prompt(sessionId, text, files)

    override suspend fun interrupt(sessionId: String): OcResponse = api.interrupt(sessionId)

    override suspend fun sessionTitle(sessionId: String): String? = api.title(sessionId)

    override suspend fun models(): List<ModelOption>? {
        val res = api.models(config.workspace.toString())
        return if (res.ok) modelOptions(res.json) else null
    }

    override suspend fun agent(name: String): AgentDetails? {
        val res = api.agents(config.workspace.toString())
        return if (res.ok) agentDetails(res.json, name) else null
    }

    override suspend fun switchModel(sessionId: String, model: ModelSelection): Boolean =
        api.switchModel(sessionId, model.providerID, model.id, model.variant).ok

    override suspend fun usage(sessionId: String, sinceMs: Long): UsageStats? {
        val first = api.messages(sessionId)
        if (!first.ok) return null
        assistantUsage(first.json, sinceMs)?.let { return it }
        // The message row can land a beat after the execution event on a busy host.
        delay(150)
        val second = api.messages(sessionId)
        if (!second.ok) return null
        return assistantUsage(second.json, sinceMs)
    }

    override suspend fun mcpServers(): Map<String, String> =
        runCatching { api.servers() }.getOrDefault(emptyMap())

    /**
     * Uses the same stop/start pair as the supervisor: [stop] kills the child and retires its
     * generation, [start] spawns a fresh one. OpenCode keeps session ids, so stored conversations
     * survive the restart; new MCP entries are read when it builds the workspace config.
     */
    override fun restart() {
        log.info("restarting opencode to reload MCP servers")
        stop()
        start()
    }

    /**
     * One long-lived subscription for the whole process. Reconnects on failure; a turn started while
     * disconnected is closed by its own idle timeout rather than hanging forever.
     */
    private suspend fun eventsLoop(gen: Int) {
        while (!stopping && gen == generation) {
            try {
                if (password.get() == null) {
                    delay(500)
                    continue
                }
                if (gen == generation) readiness.events.set(true)
                log.info("event stream connected")
                api.streamEvents { type, data ->
                    runCatching { onEvent?.invoke(type, data) }
                        .onFailure { log.warn("event handler failed for {}: {}", type, it.message) }
                }
                throw IOException("event stream ended")
            } catch (
                // The event stream fails through the HTTP client, JSON, and the handler itself.
                @Suppress("TooGenericExceptionCaught") err: Exception,
            ) {
                if (gen == generation) readiness.events.set(false)
                // Same condition as the loop: leaving here is a return, not a plain break.
                if (stopping || gen != generation) return
                log.warn("event stream error: {}; reconnecting in 2s", err.message)
                delay(2_000)
            }
        }
    }

    companion object {
        private val OPTIONAL_MCP = listOf("google-workspace", "feedback")
        private val PASSWORD_LINE = Regex("server password (\\S+)")
    }
}
