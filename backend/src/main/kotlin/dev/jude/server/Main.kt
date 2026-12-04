package dev.jude.server

import dev.jude.contracts.ToolOutcome
import dev.jude.contracts.TurnEvent
import io.modelcontextprotocol.kotlin.sdk.server.mcpStatelessStreamableHttp
import io.ktor.server.engine.EngineConnectorBuilder
import io.ktor.server.engine.EngineSSLConnectorBuilder
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.netty.NettyApplicationEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.JsonObject
import org.slf4j.LoggerFactory
import java.nio.file.Files

/**
 * Process entry point: config -> database -> HTTP. OpenCode supervision and the device channel
 * attach to the same AppContext scope as they land, so shutdown stays a single ordered sequence.
 */
// Startup is one ordered sequence: config, workspace, stores, MCP endpoints, then the bridge. The
// length is the order itself, and shutdown mirrors it.
@Suppress("LongMethod")
fun main(args: Array<String>) {
    val log = LoggerFactory.getLogger("jude.main")
    val config = try {
        ServerConfig.load(args.firstOrNull())
    } catch (
        // Config loading fails through IO, JSON, and validation; startup reports and exits.
        @Suppress("TooGenericExceptionCaught") err: Throwable,
    ) {
        log.error("configuration error: {}", err.message)
        kotlin.system.exitProcess(1)
    }

    Files.createDirectories(config.home)
    RuntimeHome.adopt(config, log)
    // A backend without a usable workspace can only serve 404s, so it must not start at all.
    try {
        Workspace.prepare(config, log)
    } catch (
        // Preparing the workspace spans filesystem, template, and config errors.
        @Suppress("TooGenericExceptionCaught") err: Exception,
    ) {
        log.error("workspace unavailable: {}", err.message)
        kotlin.system.exitProcess(1)
    }
    Files.createDirectories(config.attachmentsDir)
    val database = Database.open(config.databaseFile)
    val devices = Devices(database)
    val pairing = PairingCodes(config.pairingFile)
    val tls = if (config.tls) Tls.prepare(config, log) else null
    if (config.tls && tls == null) {
        log.warn("config.tls is true but no certificate is available; serving plain HTTP")
    }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val readiness = Readiness()
    val device = DeviceChannel()
    val attachments = Attachments(config.attachmentsDir, database)
    val soniox = SonioxKeys(config)
    val bridge = OpencodeBridge(config, readiness, scope)
    val sessions = Sessions(database, bridge)
    val turns = TurnRegistry()
    bridge.onEvent = turns::onEvent
    val settings = AssistantSettingsService(config, bridge)
    val memories = MemoryService(database)
    val notes = NotesService(database)
    val conversations = ConversationService(
        database,
        currentConversation = { turns.soleTurn()?.conversationId },
        onHits = { hits ->
            turns.soleTurn()?.let { turn -> hits.forEach { hit -> turn.recall(hit) } }
        },
    )
    val weather = WeatherService()
    val fileService = FileService(attachments)
    val mcpServers = McpServers(
        file = config.mcpFile,
        onChange = { Workspace.write(config, log) },
    )
    val app = AppContext(
        config = config,
        database = database,
        devices = devices,
        pairing = pairing,
        readiness = readiness,
        device = device,
        bridge = bridge,
        sessions = sessions,
        turns = turns,
        attachments = attachments,
        soniox = soniox,
        limits = Limits(),
        settings = settings,
        scope = scope,
        memory = memories,
        notes = notes,
        mcp = mcpServers,
        tlsFingerprint = tls?.fingerprint,
    )

    kotlinx.coroutines.runBlocking {
        LegacyStateImport(config, database, attachments).run()
        attachments.prune()
        if (!devices.hasPairedDevice()) {
            pairing.issue()
            log.info("no paired device yet; use the code above with Settings -> Connection")
        } else {
            // A code from the previous process is no longer valid; do not leave it on disk.
            pairing.discard()
        }
    }

    val serverConnectors: NettyApplicationEngine.Configuration.() -> Unit = {
        connectors = if (tls != null) {
            mutableListOf(
                EngineSSLConnectorBuilder(
                    tls.keyStore,
                    "jude",
                    { tls.password.toCharArray() },
                    { tls.password.toCharArray() },
                ).apply {
                    host = config.bind
                    port = config.port
                },
            )
        } else {
            mutableListOf(
                EngineConnectorBuilder().apply {
                    host = config.bind
                    port = config.port
                },
            )
        }
    }
    val server = embeddedServer(Netty, configure = serverConnectors) { module(app) }

    // Phone tools are served on loopback only: OpenCode runs next to this process, the phone never
    // reaches these ports. Memory and notes tools share the same server/port, so only the router changes.
    val mcpStoppers = mutableListOf<() -> Unit>()
    val tools = AssistantToolRouter(
        // Turns are serialised, so the sole running turn names the phone this call belongs to.
        phone = { name, args -> phoneTool(device, turns, name, args) },
        memory = { name, args -> memories.call(name, args) },
        notes = { name, args -> notes.call(name, args) },
        conversations = { name, args -> conversations.call(name, args) },
        weather = { name, args -> weather.call(name, args) },
        files = { name, args -> fileService.call(name, args) },
        onCard = { card -> turns.soleTurn()?.card(card) },
        onMemorySuggestion = { id, key, value ->
            turns.soleTurn()?.memorySuggestion(id, key, value)
        },
    )
    val phoneMcp = phoneToolServer { name, args -> tools.call(name, args) }.server
    val phoneEngine = embeddedServer(Netty, port = config.mcpPort, host = "127.0.0.1") {
        mcpStatelessStreamableHttp { phoneMcp }
    }
    phoneEngine.start(wait = false)
    mcpStoppers += { phoneEngine.stop(1_000, 5_000) }
    log.info("phone MCP on http://127.0.0.1:{}/mcp ({} tools)", config.mcpPort, phoneServerTools.size)

    val feedback = FeedbackService(config.feedbackRepo, config.githubToken, device)
    val feedbackMcp = feedbackToolServer { name, args ->
        if (name != "file_issue") {
            ToolOutcome(false, "unknown feedback tool: $name")
        } else {
            val outcome = feedbackTool(feedback, device, turns, args)
            val turn = turns.soleTurn()
            PermissionCards.feedback(args, outcome)?.let { card -> turn?.card(card) }
            PermissionCards.feedbackError(args, outcome)?.let { text ->
                turn?.send(TurnEvent.Notice(text, ok = false))
            }
            outcome
        }
    }.server
    val feedbackEngine = embeddedServer(Netty, port = config.feedbackMcpPort, host = "127.0.0.1") {
        mcpStatelessStreamableHttp { feedbackMcp }
    }
    feedbackEngine.start(wait = false)
    mcpStoppers += { feedbackEngine.stop(1_000, 5_000) }
    log.info(
        "feedback MCP on http://127.0.0.1:{}/mcp (repo={}, github={})",
        config.feedbackMcpPort,
        config.feedbackRepo,
        if (config.githubToken != null) "configured" else "missing token",
    )

    // Started after the MCP endpoints exist so OpenCode's catalog discovery has something to reach.
    bridge.start()

    Runtime.getRuntime().addShutdownHook(
        Thread {
            log.info("shutting down")
            bridge.stop()
            scope.cancel()
            mcpStoppers.forEach { runCatching { it() } }
            server.stop(gracePeriodMillis = 2_000, timeoutMillis = 10_000)
            database.close()
        },
    )

    log.info(
        "jude backend {} on {}://{}:{} (config={}, workspace={})",
        AppContext.Version,
        if (tls != null) "https" else "http",
        config.bind,
        config.port,
        config.configFile,
        config.workspace,
    )
    if (tls != null) log.info("TLS certificate SHA-256 fingerprint: {}", tls.fingerprint)
    server.start(wait = true)
}

/** Routes a phone MCP tool to the turn's device, or the sole phone for a bootstrap turn. */
private suspend fun phoneTool(
    device: DeviceChannel,
    turns: TurnRegistry,
    name: String,
    args: JsonObject,
): ToolOutcome {
    val target = turns.soleTurn()?.deviceId ?: device.onlyConnectedDeviceId()
        ?: return ToolOutcome(false, "No active conversation or single connected phone to send this action to.")
    return device.call(target, name, args)
}

/** Files feedback only after the turn's phone, or the sole phone, allows it. */
private suspend fun feedbackTool(
    feedback: FeedbackService,
    device: DeviceChannel,
    turns: TurnRegistry,
    args: JsonObject,
): ToolOutcome {
    val turn = turns.soleTurn()
    val target = turn?.deviceId ?: device.onlyConnectedDeviceId()
        ?: return ToolOutcome(false, "No active conversation or single connected phone to ask for confirmation.")
    return feedback.fileIssue(target, turn?.conversationId, args)
}
