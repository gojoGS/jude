package dev.jude.server

import dev.jude.contracts.AttachmentPayload
import dev.jude.contracts.AutomationHook
import dev.jude.contracts.AutomationHookArgs
import dev.jude.contracts.AutomationHookRequest
import dev.jude.contracts.AutomationHookResponse
import dev.jude.contracts.AutomationHookResult
import dev.jude.contracts.AutomationLimits
import dev.jude.contracts.BackupPayload
import dev.jude.contracts.BackupRestoreModes
import dev.jude.contracts.ChatRequest
import dev.jude.contracts.ConversationRef
import dev.jude.contracts.ConversationsResponse
import dev.jude.contracts.CreateDeviceRequest
import dev.jude.contracts.DeviceInfo
import dev.jude.contracts.DeviceResult
import dev.jude.contracts.DeviceTokenResponse
import dev.jude.contracts.DevicesResponse
import dev.jude.contracts.ErrorBody
import dev.jude.contracts.Health
import dev.jude.contracts.InstructionsUpdate
import dev.jude.contracts.JudeJson
import dev.jude.contracts.ListDto
import dev.jude.contracts.ListItemCreate
import dev.jude.contracts.ListItemDone
import dev.jude.contracts.ListItemDto
import dev.jude.contracts.ListsResponse
import dev.jude.contracts.McpRestartResponse
import dev.jude.contracts.McpServerCreate
import dev.jude.contracts.McpServerUpdate
import dev.jude.contracts.McpServersResponse
import dev.jude.contracts.MemoriesResponse
import dev.jude.contracts.MemoryDto
import dev.jude.contracts.MemorySuggestionAccept
import dev.jude.contracts.MemorySuggestionDto
import dev.jude.contracts.MemorySuggestionsResponse
import dev.jude.contracts.MemoryUpdate
import dev.jude.contracts.ModelUpdate
import dev.jude.contracts.NoteDto
import dev.jude.contracts.NoteUpsert
import dev.jude.contracts.NotesResponse
import dev.jude.contracts.NotesTools
import dev.jude.contracts.OkBody
import dev.jude.contracts.PairCodeResponse
import dev.jude.contracts.PairRequest
import dev.jude.contracts.PairResponse
import dev.jude.contracts.SnapshotAck
import dev.jude.contracts.SonioxKeyRequest
import dev.jude.contracts.StepsUpdate
import dev.jude.contracts.TlsFingerprintResponse
import dev.jude.contracts.ToolWire
import dev.jude.contracts.TurnEvent
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.createApplicationPlugin
import io.ktor.server.application.install
import io.ktor.server.auth.Authentication
import io.ktor.server.auth.UserIdPrincipal
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.bearer
import io.ktor.server.auth.principal
import io.ktor.server.plugins.callid.CallId
import io.ktor.server.plugins.callid.callId
import io.ktor.server.plugins.calllogging.CallLogging
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.plugins.statuspages.StatusPages
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.server.request.receive
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondOutputStream
import io.ktor.server.response.respondTextWriter
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.routing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.slf4j.LoggerFactory
import org.slf4j.event.Level
import io.ktor.util.AttributeKey
import java.nio.file.Files
import java.util.UUID

private val startedAtKey = AttributeKey<Long>("jude.startedAt")

private const val DEVICE_HEARTBEAT_MS = 20_000L
private const val HELLO_FRAME = """{"type":"hello","server":"jude-backend"}"""
private const val SESSION_RESET_NOTICE =
    "Session reset - earlier context in this conversation was not carried over."

/** The config token is the bootstrap/admin credential; devices carry their own tokens. */
private const val BOOTSTRAP_PRINCIPAL = "bootstrap"
private const val PAIRING_ERROR = "pairing code is invalid or expired"

private fun devicePrincipal(id: String) = "device:$id"

private fun ApplicationCall.isBootstrap(): Boolean =
    principal<UserIdPrincipal>()?.name == BOOTSTRAP_PRINCIPAL

/** Device id of the bearer that authenticated this call, or null for the bootstrap token. */
private fun ApplicationCall.authenticatedDeviceId(): String? {
    val name = principal<UserIdPrincipal>()?.name ?: return null
    if (!name.startsWith("device:")) return null
    return name.removePrefix("device:")
}

/** Everything a route needs. Subsystems are added here as they land, not as globals. */
// The constructor is the dependency graph: one parameter per subsystem, wired once at startup.
@Suppress("LongParameterList")
class AppContext(
    val config: ServerConfig,
    val database: Database,
    val devices: Devices,
    val pairing: PairingCodes,
    val readiness: Readiness,
    val device: DeviceChannel,
    val bridge: OcGateway,
    val sessions: Sessions,
    val turns: TurnRegistry,
    val attachments: Attachments,
    val soniox: SonioxKeys,
    val limits: Limits,
    val settings: AssistantSettingsService,
    val scope: CoroutineScope,
    /** Memory and notes are shared with the MCP tool server so both surfaces use one store. */
    val memory: MemoryService = MemoryService(database),
    val notes: NotesService = NotesService(database),
    /** Export/restore of the zip's `backend.json`; uses the same stores as the knowledge routes. */
    val backup: BackupService = BackupService(database, settings),
    /** User-configured remote MCP servers; writes regenerate the workspace config in production. */
    val mcp: McpServers = McpServers(config.mcpFile),
    /** SHA-256 of the leaf certificate when TLS is enabled; null on plain HTTP. */
    val tlsFingerprint: String? = null,
) {
    suspend fun health(): Health = readiness.snapshot(
        version = Version,
        conversations = database.conversationCount(),
        feedbackConfigured = config.githubToken != null,
        phone = device.connected,
        pendingCalls = device.pendingCount,
        // Read live: a workspace deleted while the backend runs must show up immediately.
        workspace = Files.isDirectory(config.workspace),
    )

    companion object {
        const val Version = "2.0.0-dev"
    }
}

// One route table: the function length is the set of registered endpoints, and splitting it would
// scatter the shared install/authenticate pipeline. The file-size budget keeps it from growing.
@Suppress("LongMethod", "CyclomaticComplexMethod")
fun Application.module(app: AppContext) {
    val log = LoggerFactory.getLogger("jude.http")
    val token = app.config.token

    install(CallId) {
        generate { UUID.randomUUID().toString() }
        replyToHeader("X-Request-Id")
    }

    install(createApplicationPlugin("RequestTiming") {
        onCall { call -> call.attributes.put(startedAtKey, System.nanoTime()) }
    })

    install(CallLogging) {
        level = Level.INFO
        format { call ->
            val status = call.response.status()?.value ?: 0
            val started = call.attributes.getOrNull(startedAtKey)
            val elapsedMs = started?.let { (System.nanoTime() - it) / 1_000_000 } ?: 0
            "id=${call.callId} ${call.request.httpMethod.value} ${call.request.path()} -> $status (${elapsedMs}ms)"
        }
    }

    install(ContentNegotiation) {
        json(JudeJson)
    }

    install(StatusPages) {
        exception<Throwable> { call, cause ->
            log.error("unhandled request failure id={}", call.callId, cause)
            if (call.response.status() == null) {
                call.respond(HttpStatusCode.InternalServerError, ErrorBody(cause.message ?: "internal error"))
            }
        }
        status(HttpStatusCode.NotFound) { call, status ->
            call.respond(status, ErrorBody("not found"))
        }
    }

    install(Authentication) {
        bearer("phone") {
            authenticate { credential ->
                when {
                    constantTimeEquals(credential.token, token) -> UserIdPrincipal(BOOTSTRAP_PRINCIPAL)
                    else -> app.devices.authenticate(credential.token)
                        ?.let { UserIdPrincipal(devicePrincipal(it.id)) }
                }
            }
        }
    }

    routing {
        // Unauthenticated: liveness and readiness, pairing, and the public TLS digest. Nothing else.
        get("/health") {
            call.respond(HttpStatusCode.OK, app.health())
        }

        get("/tls/fingerprint") {
            val fingerprint = app.tlsFingerprint
                ?: return@get call.respond(HttpStatusCode.NotFound, ErrorBody("TLS is not enabled"))
            call.respond(HttpStatusCode.OK, TlsFingerprintResponse(fingerprint))
        }

        // Code-gated pairing, so a phone never has to carry a 64-character secret by hand. Errors
        // stay identical for every failure so a caller cannot probe device names or codes.
        post("/pair") {
            val limiter = app.limits.pairAttempts(call.request.local.remoteHost)
            if (!limiter.tryAcquire()) {
                call.response.header("Retry-After", limiter.retryAfterSeconds().toString())
                return@post call.respond(HttpStatusCode.TooManyRequests, ErrorBody(PAIRING_ERROR))
            }
            val body = runCatching { call.receive<PairRequest>() }.getOrNull()
                ?: return@post call.respond(HttpStatusCode.BadRequest, ErrorBody(PAIRING_ERROR))
            if (!app.pairing.consume(body.code.trim())) {
                return@post call.respond(HttpStatusCode.BadRequest, ErrorBody(PAIRING_ERROR))
            }
            val issued = app.devices.create(body.deviceName)
            call.respond(
                HttpStatusCode.OK,
                PairResponse(
                    deviceId = issued.deviceId,
                    token = issued.token,
                    serverName = app.config.serverName,
                    tlsFingerprint = app.tlsFingerprint,
                ),
            )
        }

        authenticate("phone") {
            // ---------------------------------------------------------------- devices

            post("/devices") {
                if (!call.isBootstrap()) {
                    return@post call.respond(HttpStatusCode.Forbidden, ErrorBody("bootstrap token required"))
                }
                val body = call.receive<CreateDeviceRequest>()
                val issued = app.devices.create(body.name)
                call.respond(HttpStatusCode.Created, DeviceTokenResponse(issued.deviceId, issued.token))
            }

            get("/devices") {
                // A paired phone needs this list for Settings → Devices. The response has names
                // and dates only: no token or hash ever leaves Devices. Creating and revoking
                // devices stay bootstrap-only below.
                val devices: List<DeviceInfo> = app.devices.list().map { app.devices.toInfo(it) }
                call.respond(HttpStatusCode.OK, DevicesResponse(devices))
            }

            post("/devices/{id}/rotate") {
                val id = call.parameters["id"].orEmpty()
                if (!call.isBootstrap() && call.authenticatedDeviceId() != id) {
                    return@post call.respond(HttpStatusCode.Forbidden, ErrorBody("not allowed for this device"))
                }
                val issued = app.devices.rotate(id)
                    ?: return@post call.respond(HttpStatusCode.NotFound, ErrorBody("device not found"))
                call.respond(HttpStatusCode.OK, DeviceTokenResponse(issued.deviceId, issued.token))
            }

            delete("/devices/{id}") {
                if (!call.isBootstrap()) {
                    return@delete call.respond(HttpStatusCode.Forbidden, ErrorBody("bootstrap token required"))
                }
                val id = call.parameters["id"].orEmpty()
                if (!app.devices.revoke(id)) {
                    return@delete call.respond(HttpStatusCode.NotFound, ErrorBody("device not found"))
                }
                call.respond(HttpStatusCode.OK, OkBody(ok = true))
            }

            post("/pair/code") {
                if (!call.isBootstrap()) {
                    return@post call.respond(HttpStatusCode.Forbidden, ErrorBody("bootstrap token required"))
                }
                val issued = app.pairing.issue()
                call.respond(
                    HttpStatusCode.OK,
                    PairCodeResponse(
                        code = issued.code,
                        expiresAt = issued.expiresAt,
                        file = app.config.pairingFile.toString(),
                    ),
                )
            }

            // ------------------------------------------------------------- MCP servers
            // The phone's Settings → Tools screen. Tokens go in and never come back out; the
            // agent's `/api/mcp` catalog is read live and is allowed to be unavailable.

            get("/mcp/servers") {
                val states = runCatching { app.bridge.mcpServers() }.getOrDefault(emptyMap())
                val servers = app.mcp.list().map { server ->
                    val connected = server.enabled && mcpState(states, server.name) == "connected"
                    // `/api/mcp` reports connection state only; there is no tool catalog endpoint
                    // in the API this backend uses, so the count stays zero rather than guessing.
                    server.toDto(connected = connected, toolCount = 0)
                }
                call.respond(HttpStatusCode.OK, McpServersResponse(servers))
            }

            post("/mcp/servers") {
                val body = runCatching { call.receive<McpServerCreate>() }.getOrNull()
                    ?: return@post call.respond(
                        HttpStatusCode.BadRequest,
                        ErrorBody("a JSON body with name and url is required"),
                    )
                respondMcpSave(call, app.mcp.add(body), HttpStatusCode.Created)
            }

            patch("/mcp/servers/{id}") {
                updateMcpServer(call, app)
            }

            put("/mcp/servers/{id}") {
                updateMcpServer(call, app)
            }

            delete("/mcp/servers/{id}") {
                val id = call.parameters["id"].orEmpty()
                if (!app.mcp.delete(id)) {
                    return@delete call.respond(HttpStatusCode.NotFound, ErrorBody("MCP server not found"))
                }
                call.respond(HttpStatusCode.OK, OkBody(ok = true))
            }

            post("/mcp/restart") {
                try {
                    // Stopping the child waits for the port to be released; keep that off the
                    // request event loop.
                    withContext(Dispatchers.IO) { app.bridge.restart() }
                    call.respond(
                        HttpStatusCode.OK,
                        McpRestartResponse(
                            ok = true,
                            message = "OpenCode is restarting; the enabled MCP servers reconnect shortly.",
                        ),
                    )
                } catch (
                    // Restarting the external gateway can fail in any layer; the route reports it.
                    @Suppress("TooGenericExceptionCaught") err: Exception,
                ) {
                    log.warn("OpenCode restart failed: {}", err.message)
                    call.respond(
                        HttpStatusCode.InternalServerError,
                        ErrorBody("could not restart OpenCode: ${err.message ?: "unknown error"}"),
                    )
                }
            }

            get("/conversations") {
                // OpenCode owns the title once a session exists; the pushed snapshot is the fallback.
                val conversations = app.database.listConversations().map { conversation ->
                    val title = conversation.sessionID
                        ?.let { runCatching { app.bridge.sessionTitle(it) }.getOrNull() }
                        ?: conversation.title
                    conversation.copy(title = title)
                }
                call.respond(HttpStatusCode.OK, ConversationsResponse(conversations))
            }

            // The phone's only inbound channel: it connects out, so no port is opened on the device.
            // Written as a raw SSE stream; the plugin path buffered frames instead of flushing them.
            get("/device/stream") {
                call.respondTextWriter(ContentType.Text.EventStream) {
                    val connection = app.device.attach()
                    try {
                        write("data: $HELLO_FRAME\n\n")
                        flush()
                        @Suppress("LoopWithTooManyJumpStatements")
                        while (true) {
                            val received = withTimeoutOrNull(DEVICE_HEARTBEAT_MS) {
                                connection.frames.receiveCatching()
                            }
                            if (received == null) {
                                write(": ping\n\n")
                                flush()
                                continue
                            }
                            val frame = received.getOrNull() ?: break
                            when (frame) {
                                is DeviceFrame.Payload -> write("data: ${frame.json}\n\n")
                                DeviceFrame.Ping -> write(": ping\n\n")
                            }
                            flush()
                        }
                    } catch (_: java.io.IOException) {
                        // Phone dropped the socket; the finally block reports it.
                    } finally {
                        app.device.detach(connection)
                    }
                }
            }

            post("/device/result") {
                val body = call.receive<DeviceResult>()
                if (app.device.complete(body)) {
                    call.respond(HttpStatusCode.OK, OkBody(ok = true))
                } else {
                    call.respond(HttpStatusCode.NotFound, ErrorBody("unknown callId"))
                }
            }

            // One automation fired by a host script. The phone is the source of truth for which
            // ids exist and which are enabled, so the route asks it instead of keeping a registry
            // that every save, pause, delete, and boot would have to keep fresh.
            post("/automations/hooks") {
                val body = runCatching { call.receive<AutomationHookRequest>() }.getOrNull()
                    ?: return@post call.respond(
                        HttpStatusCode.BadRequest,
                        ErrorBody("a JSON body with an automation id is required"),
                    )
                if (body.id <= 0L) {
                    return@post call.respond(
                        HttpStatusCode.BadRequest,
                        ErrorBody("id must be a positive automation id"),
                    )
                }
                if (body.text.length > AutomationLimits.HOOK_TEXT_MAX) {
                    return@post call.respond(
                        HttpStatusCode.PayloadTooLarge,
                        ErrorBody(
                            "text can be at most ${AutomationLimits.HOOK_TEXT_MAX} characters",
                        ),
                    )
                }
                if (!app.device.connected) {
                    return@post call.respond(
                        HttpStatusCode.Conflict,
                        ErrorBody("phone is not connected"),
                    )
                }
                val outcome = app.device.call(
                    AutomationHook.TOOL,
                    ToolWire.encodeArgs(AutomationHookArgs(id = body.id, text = body.text)),
                )
                val result = ToolWire.decodeResult(AutomationHook.TOOL, outcome.data)
                    as? AutomationHookResult
                if (outcome.ok) {
                    return@post call.respond(
                        HttpStatusCode.Accepted,
                        AutomationHookResponse(
                            automationId = body.id,
                            status = result?.status.orEmpty(),
                        ),
                    )
                }
                val rejection = result?.message.orEmpty()
                when (result?.code) {
                    AutomationHook.UNKNOWN,
                    AutomationHook.DISABLED,
                    -> call.respond(
                        HttpStatusCode.NotFound,
                        ErrorBody(
                            rejection.ifBlank {
                                "no enabled webhook automation with id ${body.id}"
                            },
                        ),
                    )

                    AutomationHook.TEXT_TOO_LONG -> call.respond(
                        HttpStatusCode.PayloadTooLarge,
                        ErrorBody(rejection.ifBlank { "webhook text is too long" }),
                    )

                    else -> {
                        // The stream can drop between the health read and the answer.
                        if (!app.device.connected) {
                            call.respond(
                                HttpStatusCode.Conflict,
                                ErrorBody("phone is not connected"),
                            )
                        } else {
                            call.respond(
                                HttpStatusCode.BadGateway,
                                ErrorBody(
                                    outcome.message.ifBlank { "the phone rejected the request" },
                                ),
                            )
                        }
                    }
                }
            }

            post("/chat") {
                val body = call.receive<ChatRequest>()
                val conversationId = body.conversationId.ifBlank { "default" }
                val text = body.text.trim()
                val files = mutableListOf<JsonObject>()
                body.attachment?.let { attachment ->
                    files += buildJsonObject {
                        put("uri", "data:${attachment.mime};base64,${attachment.data}")
                        put("name", attachment.name)
                    }
                }
                body.attachmentId?.let { id ->
                    val stored = app.attachments.dataUrl(id)
                        ?: return@post call.respond(HttpStatusCode.NotFound, ErrorBody("attachment not found"))
                    val (name, url) = stored
                    files += buildJsonObject {
                        put("uri", url)
                        put("name", name)
                    }
                }

                when {
                    text.isEmpty() && files.isEmpty() ->
                        return@post call.respond(HttpStatusCode.BadRequest, ErrorBody("text or attachment required"))

                    !app.limits.chat.tryAcquire() ->
                        return@post call.respond(HttpStatusCode.TooManyRequests, ErrorBody("too many turns, retry shortly"))

                    app.turns.find(conversationId) != null ->
                        return@post call.respond(HttpStatusCode.Conflict, ErrorBody("turn already running"))

                    !app.bridge.waitForTools() ->
                        return@post call.respond(
                            HttpStatusCode.ServiceUnavailable,
                            ErrorBody("assistant tools are still starting"),
                        )
                }

                val handle = try {
                    app.sessions.ensure(conversationId)
                } catch (
                    // Session creation spans OpenCode and the database; any failure is a 503 here.
                    @Suppress("TooGenericExceptionCaught") err: Exception,
                ) {
                    log.error("session create failed for conversation={}", conversationId, err)
                    return@post call.respond(
                        HttpStatusCode.ServiceUnavailable,
                        ErrorBody("assistant session could not be created"),
                    )
                }

                val memoryBlock = memoryPromptBlock(app.database.memories())
                val instructionsBlock = instructionsPromptBlock(app.settings.instructions())
                val contextBlock = turnContextBlock(body.context)

                call.respondTextWriter(ContentType.Text.EventStream) {
                    val sink: suspend (TurnEvent) -> Unit = { event ->
                        write("data: ${JudeJson.encodeToString(TurnEvent.serializer(), event)}\n\n")
                        flush()
                    }
                    val turnStartedAt = System.currentTimeMillis()
                    fun turnFor(sessionID: String) = Turn(
                        conversationId = conversationId,
                        sessionID = sessionID,
                        usageReader = { app.bridge.usage(sessionID, turnStartedAt) },
                        usageSink = { usage -> app.database.addUsage(conversationId, usage) },
                        sink = sink,
                    )
                    var turn = turnFor(handle.id)
                    if (!app.turns.register(turn)) {
                        runCatching { sink(TurnEvent.Failed("turn already running")) }
                        return@respondTextWriter
                    }
                    val message = text.ifEmpty { "Please look at the attached file." }
                    val promptText = composePrompt(
                        replyLanguageDirective(body.language),
                        instructionsBlock,
                        memoryBlock,
                        contextBlock,
                        message,
                    )
                    try {
                        turn.send(TurnEvent.Start(turn.sessionID))
                        if (handle.recreated) turn.send(TurnEvent.Notice(SESSION_RESET_NOTICE))
                        val model = app.settings.model()
                        if (model != null && !app.bridge.switchModel(turn.sessionID, model)) {
                            turn.finish(
                                TurnEvent.Failed(
                                    "model ${model.providerID}/${model.id} could not be applied",
                                ),
                            )
                            return@respondTextWriter
                        }
                        var prompt = app.bridge.prompt(turn.sessionID, promptText, files)
                        if (prompt.status == 404) {
                            // The stored session vanished under us (workspace moved, OpenCode data
                            // cleared). Start a fresh one and retry the prompt exactly once.
                            app.turns.remove(turn)
                            val recreated = try {
                                app.sessions.recreate(conversationId)
                            } catch (
                                // Recreating spans OpenCode and the database; report and stop the turn.
                                @Suppress("TooGenericExceptionCaught") err: Exception,
                            ) {
                                log.error("session recreate failed for conversation={}", conversationId, err)
                                runCatching { sink(TurnEvent.Failed("assistant session could not be recreated")) }
                                return@respondTextWriter
                            }
                            turn = turnFor(recreated)
                            if (!app.turns.register(turn)) {
                                runCatching { sink(TurnEvent.Failed("turn already running")) }
                                return@respondTextWriter
                            }
                            turn.send(TurnEvent.Start(turn.sessionID))
                            turn.send(TurnEvent.Notice(SESSION_RESET_NOTICE))
                            if (model != null && !app.bridge.switchModel(turn.sessionID, model)) {
                                turn.finish(
                                    TurnEvent.Failed(
                                        "model ${model.providerID}/${model.id} could not be applied",
                                    ),
                                )
                                return@respondTextWriter
                            }
                            prompt = app.bridge.prompt(turn.sessionID, promptText, files)
                        }
                        if (!prompt.ok) {
                            turn.finish(
                                TurnEvent.Failed("prompt rejected: ${prompt.status} ${prompt.text.take(200)}"),
                            )
                            return@respondTextWriter
                        }
                        val finished = withTimeoutOrNull(app.config.turnIdleTimeoutMs) { turn.done.await() }
                        if (finished == null) {
                            turn.finish(TurnEvent.Failed("turn timed out"))
                        }
                    } catch (disconnect: java.io.IOException) {
                        // The phone dropped mid-turn: stop the agent instead of letting it run on.
                        log.info("client disconnected from conversation={}: {}", conversationId, disconnect.message)
                        runCatching { app.bridge.interrupt(turn.sessionID) }
                    } finally {
                        app.turns.remove(turn)
                    }
                }
            }

            post("/chat/cancel") {
                val body = call.receive<ConversationRef>()
                val conversationId = body.conversationId.ifBlank { "default" }
                val turn = app.turns.find(conversationId)
                    ?: return@post call.respond(HttpStatusCode.NotFound, ErrorBody("no active turn"))
                app.bridge.interrupt(turn.sessionID)
                turn.finish(TurnEvent.Cancelled(turn.text()))
                call.respond(HttpStatusCode.OK, OkBody(ok = true))
            }

            post("/conversation/reset") {
                val body = call.receive<ConversationRef>()
                val conversationId = body.conversationId.ifBlank { "default" }
                app.turns.find(conversationId)?.let { turn ->
                    runCatching { turn.finish(TurnEvent.Cancelled(turn.text())) }
                    app.turns.remove(turn)
                }
                app.sessions.reset(conversationId)
                call.respond(HttpStatusCode.OK, OkBody(ok = true))
            }

            put("/conversations/{id}") {
                val id = call.parameters["id"]?.trim().orEmpty()
                if (!validConversationId(id)) {
                    return@put call.respond(HttpStatusCode.BadRequest, ErrorBody("invalid conversation id"))
                }
                val raw = call.receive<JsonObject>()
                val snapshot = try {
                    normalizeSnapshot(snapshotFrom(raw))
                } catch (
                    // Snapshot parsing rejects malformed JSON through several exception types.
                    @Suppress("TooGenericExceptionCaught") err: Exception,
                ) {
                    return@put call.respond(HttpStatusCode.BadRequest, ErrorBody(err.message ?: "invalid snapshot"))
                }
                val (applied, updatedAt) = app.database.putSnapshot(id, snapshot)
                // A brand-new conversation is pushed with no messages. Clearing the session mapping
                // guarantees it gets its own OpenCode session even if the id was used before.
                if (applied && snapshot.messages.isEmpty()) app.database.clearSession(id)
                call.respond(HttpStatusCode.OK, SnapshotAck(ok = true, applied = applied, id = id, updatedAt = updatedAt))
            }

            delete("/conversations/{id}") {
                val id = call.parameters["id"]?.trim().orEmpty()
                if (!validConversationId(id)) {
                    return@delete call.respond(HttpStatusCode.BadRequest, ErrorBody("invalid conversation id"))
                }
                app.turns.find(id)?.let { turn ->
                    runCatching { turn.finish(TurnEvent.Cancelled(turn.text())) }
                    app.turns.remove(turn)
                }
                app.sessions.reset(id)
                call.respond(HttpStatusCode.OK, OkBody(ok = true))
            }

            // ------------------------------------------------------------ knowledge
            // The in-app Knowledge tab reads and edits the same stores as the MCP tools.

            get("/memories") {
                call.respond(
                    HttpStatusCode.OK,
                    MemoriesResponse(app.memory.all().map { it.toDto() }),
                )
            }

            put("/memories/{key}") {
                val key = call.parameters["key"].orEmpty()
                val body = call.receive<MemoryUpdate>()
                try {
                    val entry = app.memory.update(key, body.value)
                        ?: return@put call.respond(
                            HttpStatusCode.NotFound,
                            ErrorBody("no memory with key \"$key\""),
                        )
                    call.respond(HttpStatusCode.OK, entry.toDto())
                } catch (invalid: IllegalArgumentException) {
                    call.respond(HttpStatusCode.BadRequest, ErrorBody(invalid.message ?: "invalid memory"))
                }
            }

            delete("/memories/{key}") {
                val key = call.parameters["key"].orEmpty()
                try {
                    if (!app.memory.forget(key)) {
                        return@delete call.respond(
                            HttpStatusCode.NotFound,
                            ErrorBody("no memory with key \"$key\""),
                        )
                    }
                    call.respond(HttpStatusCode.OK, OkBody(ok = true))
                } catch (invalid: IllegalArgumentException) {
                    call.respond(HttpStatusCode.BadRequest, ErrorBody(invalid.message ?: "invalid memory key"))
                }
            }

            get("/memories/suggestions") {
                call.respond(
                    HttpStatusCode.OK,
                    MemorySuggestionsResponse(app.memory.suggestions().map { it.toDto() }),
                )
            }

            post("/memories/suggestions/{id}/accept") {
                val id = call.parameters["id"]?.toLongOrNull()
                    ?: return@post call.respond(HttpStatusCode.BadRequest, ErrorBody("invalid suggestion id"))
                val body = call.receive<MemorySuggestionAccept>()
                try {
                    val entry = app.memory.accept(id, body.value?.trim()?.takeIf { it.isNotEmpty() })
                        ?: return@post call.respond(
                            HttpStatusCode.NotFound,
                            ErrorBody("no suggestion with id $id"),
                        )
                    call.respond(HttpStatusCode.OK, entry.toDto())
                } catch (invalid: IllegalArgumentException) {
                    call.respond(HttpStatusCode.BadRequest, ErrorBody(invalid.message ?: "invalid memory"))
                }
            }

            delete("/memories/suggestions/{id}") {
                val id = call.parameters["id"]?.toLongOrNull()
                    ?: return@delete call.respond(HttpStatusCode.BadRequest, ErrorBody("invalid suggestion id"))
                if (!app.memory.dismiss(id)) {
                    return@delete call.respond(HttpStatusCode.NotFound, ErrorBody("no suggestion with id $id"))
                }
                call.respond(HttpStatusCode.OK, OkBody(ok = true))
            }

            get("/notes") {
                val query = call.request.queryParameters["q"]?.trim()?.takeIf { it.isNotEmpty() }
                val notes = app.notes.notes(query, NotesTools.MAX_NOTES)
                call.respond(HttpStatusCode.OK, NotesResponse(notes.map { it.toDto() }))
            }

            post("/notes") {
                val body = call.receive<NoteUpsert>()
                try {
                    call.respond(HttpStatusCode.OK, app.notes.noteSave(body.title, body.body).toDto())
                } catch (invalid: IllegalArgumentException) {
                    call.respond(HttpStatusCode.BadRequest, ErrorBody(invalid.message ?: "invalid note"))
                }
            }

            delete("/notes") {
                val title = call.request.queryParameters["title"].orEmpty().trim()
                if (title.isEmpty()) {
                    return@delete call.respond(HttpStatusCode.BadRequest, ErrorBody("note title required"))
                }
                try {
                    if (!app.notes.noteDelete(title)) {
                        return@delete call.respond(
                            HttpStatusCode.NotFound,
                            ErrorBody("no note titled \"$title\""),
                        )
                    }
                    call.respond(HttpStatusCode.OK, OkBody(ok = true))
                } catch (invalid: IllegalArgumentException) {
                    call.respond(HttpStatusCode.BadRequest, ErrorBody(invalid.message ?: "invalid note title"))
                }
            }

            get("/lists") {
                val lists = app.notes.listSummaries().map { summary ->
                    ListDto(
                        name = summary.name,
                        items = app.notes.listItems(summary.name).map { it.toDto() },
                    )
                }
                call.respond(HttpStatusCode.OK, ListsResponse(lists))
            }

            post("/lists/{name}/items") {
                val name = call.parameters["name"].orEmpty()
                val body = call.receive<ListItemCreate>()
                try {
                    call.respond(HttpStatusCode.OK, app.notes.listAdd(name, body.text).item.toDto())
                } catch (invalid: IllegalArgumentException) {
                    call.respond(HttpStatusCode.BadRequest, ErrorBody(invalid.message ?: "invalid list item"))
                }
            }

            post("/lists/{name}/items/{id}/done") {
                val name = call.parameters["name"].orEmpty()
                val id = call.parameters["id"]?.toLongOrNull()
                    ?: return@post call.respond(HttpStatusCode.BadRequest, ErrorBody("invalid item id"))
                val body = call.receive<ListItemDone>()
                try {
                    if (app.notes.listItems(name).none { it.id == id } || !app.notes.listSetDone(id, body.done)) {
                        return@post call.respond(HttpStatusCode.NotFound, ErrorBody("item not found"))
                    }
                    call.respond(HttpStatusCode.OK, OkBody(ok = true))
                } catch (invalid: IllegalArgumentException) {
                    call.respond(HttpStatusCode.BadRequest, ErrorBody(invalid.message ?: "invalid list name"))
                }
            }

            delete("/lists/{name}/items/{id}") {
                val name = call.parameters["name"].orEmpty()
                val id = call.parameters["id"]?.toLongOrNull()
                    ?: return@delete call.respond(HttpStatusCode.BadRequest, ErrorBody("invalid item id"))
                try {
                    if (app.notes.listItems(name).none { it.id == id } || !app.notes.listDelete(id)) {
                        return@delete call.respond(HttpStatusCode.NotFound, ErrorBody("item not found"))
                    }
                    call.respond(HttpStatusCode.OK, OkBody(ok = true))
                } catch (invalid: IllegalArgumentException) {
                    call.respond(HttpStatusCode.BadRequest, ErrorBody(invalid.message ?: "invalid list name"))
                }
            }

            get("/assistant/settings") {
                try {
                    call.respond(HttpStatusCode.OK, app.settings.current())
                } catch (unavailable: OpenCodeUnavailable) {
                    call.respond(HttpStatusCode.ServiceUnavailable, ErrorBody(unavailable.message ?: "OpenCode unavailable"))
                }
            }

            put("/assistant/model") {
                val body = call.receive<ModelUpdate>()
                try {
                    call.respond(HttpStatusCode.OK, app.settings.setModel(body.model))
                } catch (bad: IllegalArgumentException) {
                    call.respond(HttpStatusCode.BadRequest, ErrorBody(bad.message ?: "invalid model"))
                } catch (unavailable: OpenCodeUnavailable) {
                    call.respond(HttpStatusCode.ServiceUnavailable, ErrorBody(unavailable.message ?: "OpenCode unavailable"))
                } catch (io: java.io.IOException) {
                    call.respond(HttpStatusCode.InternalServerError, ErrorBody("cannot write settings: ${io.message}"))
                }
            }

            put("/assistant/steps") {
                val body = call.receive<StepsUpdate>()
                try {
                    call.respond(HttpStatusCode.OK, app.settings.setSteps(body.steps))
                } catch (bad: IllegalArgumentException) {
                    call.respond(HttpStatusCode.BadRequest, ErrorBody(bad.message ?: "invalid step limit"))
                } catch (broken: IllegalStateException) {
                    call.respond(HttpStatusCode.InternalServerError, ErrorBody(broken.message ?: "cannot write config"))
                } catch (io: java.io.IOException) {
                    call.respond(HttpStatusCode.InternalServerError, ErrorBody("cannot write config: ${io.message}"))
                }
            }

            put("/assistant/instructions") {
                val body = call.receive<InstructionsUpdate>()
                try {
                    call.respond(HttpStatusCode.OK, app.settings.setInstructions(body.instructions))
                } catch (bad: IllegalArgumentException) {
                    call.respond(HttpStatusCode.BadRequest, ErrorBody(bad.message ?: "invalid instructions"))
                } catch (unavailable: OpenCodeUnavailable) {
                    call.respond(HttpStatusCode.ServiceUnavailable, ErrorBody(unavailable.message ?: "OpenCode unavailable"))
                } catch (io: java.io.IOException) {
                    call.respond(HttpStatusCode.InternalServerError, ErrorBody("cannot write settings: ${io.message}"))
                }
            }

            // ---------------------------------------------------------------- backup
            // The phone builds one zip from this object plus its own preferences. Devices, tokens,
            // attachment bytes, Spotify, SMS, the event log, and self-test state never appear here.

            get("/backup/export") {
                call.respond(HttpStatusCode.OK, app.backup.export())
            }

            post("/backup/restore") {
                val mode = call.request.queryParameters["mode"]
                    ?.trim()
                    ?.lowercase()
                    ?.ifEmpty { BackupRestoreModes.MERGE }
                    ?: BackupRestoreModes.MERGE
                if (mode !in BackupRestoreModes.ALL) {
                    return@post call.respond(
                        HttpStatusCode.BadRequest,
                        ErrorBody("mode must be \"replace\" or \"merge\""),
                    )
                }
                val payload = try {
                    call.receive<BackupPayload>()
                } catch (
                    // Ktor wraps a malformed body in a few exception types; all mean 400.
                    @Suppress("TooGenericExceptionCaught") invalid: Exception,
                ) {
                    return@post call.respond(
                        HttpStatusCode.BadRequest,
                        ErrorBody("invalid backup body: ${invalid.message ?: "expected a backend.json object"}"),
                    )
                }
                try {
                    call.respond(
                        HttpStatusCode.OK,
                        app.backup.restore(payload, replace = mode == BackupRestoreModes.REPLACE),
                    )
                } catch (bad: IllegalArgumentException) {
                    call.respond(HttpStatusCode.BadRequest, ErrorBody(bad.message ?: "invalid backup entry"))
                } catch (io: java.io.IOException) {
                    call.respond(
                        HttpStatusCode.InternalServerError,
                        ErrorBody("backup restored but settings could not be written: ${io.message}"),
                    )
                }
            }

            post("/attachments") {
                val body = call.receive<AttachmentPayload>()
                val info = try {
                    app.attachments.put(body.name, body.mime, body.data)
                } catch (rejected: AttachmentRejected) {
                    val status = if (rejected.message?.contains("too large") == true) {
                        HttpStatusCode.PayloadTooLarge
                    } else {
                        HttpStatusCode.BadRequest
                    }
                    return@post call.respond(status, ErrorBody(rejected.message ?: "attachment rejected"))
                }
                call.respond(HttpStatusCode.OK, info)
            }

            get("/attachments/{id}") {
                val id = call.parameters["id"].orEmpty()
                val info = app.attachments.info(id)
                    ?: return@get call.respond(HttpStatusCode.NotFound, ErrorBody("attachment not found"))
                val path = app.attachments.pathFor(id)
                val safeName = info.name.replace(Regex("[\"\\\\\\r\\n]"), "_")
                call.response.header(
                    HttpHeaders.ContentDisposition,
                    "inline; filename=\"$safeName\"; filename*=UTF-8''${java.net.URLEncoder.encode(info.name, "UTF-8")}",
                )
                call.response.header(HttpHeaders.CacheControl, "private, max-age=31536000, immutable")
                call.respondOutputStream(ContentType.parse(info.mime), HttpStatusCode.OK, info.size) {
                    Files.newInputStream(path).use { it.copyTo(this) }
                }
            }

            post("/soniox/key") {
                val body = call.receive<SonioxKeyRequest>()
                if (!app.limits.soniox.tryAcquire()) {
                    call.response.header("Retry-After", app.limits.soniox.retryAfterSeconds().toString())
                    return@post call.respond(HttpStatusCode.TooManyRequests, ErrorBody("too many key requests"))
                }
                try {
                    call.respond(HttpStatusCode.OK, app.soniox.mint(body.usageType, body.clientRef))
                } catch (bad: IllegalArgumentException) {
                    call.respond(HttpStatusCode.BadRequest, ErrorBody(bad.message ?: "bad usageType"))
                } catch (upstream: SonioxException) {
                    log.warn("soniox mint failed: {}", upstream.message)
                    call.respond(HttpStatusCode.BadGateway, ErrorBody(upstream.message ?: "Soniox error"))
                }
            }
        }
    }
}

/** The agent reports the configured key; normalized matching tolerates a renamed display form. */
private fun mcpState(states: Map<String, String>, name: String): String? =
    states[name] ?: states.entries.firstOrNull { mcpNameKey(it.key) == mcpNameKey(name) }?.value

private suspend fun respondMcpSave(
    call: ApplicationCall,
    result: McpSaveResult,
    savedStatus: HttpStatusCode,
) {
    when (result) {
        is McpSaveResult.Saved ->
            call.respond(savedStatus, result.server.toDto(connected = false, toolCount = 0))
        is McpSaveResult.Invalid -> call.respond(HttpStatusCode.BadRequest, ErrorBody(result.message))
        is McpSaveResult.Duplicate -> call.respond(HttpStatusCode.Conflict, ErrorBody(result.message))
        is McpSaveResult.Unreachable -> call.respond(HttpStatusCode.BadGateway, ErrorBody(result.message))
        McpSaveResult.NotFound -> call.respond(HttpStatusCode.NotFound, ErrorBody("MCP server not found"))
    }
}

private suspend fun updateMcpServer(call: ApplicationCall, app: AppContext) {
    val id = call.parameters["id"].orEmpty()
    val body = runCatching { call.receive<McpServerUpdate>() }.getOrNull()
        ?: return call.respond(HttpStatusCode.BadRequest, ErrorBody("a JSON body is required"))
    respondMcpSave(call, app.mcp.update(id, body), HttpStatusCode.OK)
}

private fun MemoryEntry.toDto() = MemoryDto(key = key, value = value, updatedAt = updatedAt)

private fun MemorySuggestion.toDto() =
    MemorySuggestionDto(id = id, key = key, value = value, createdAt = createdAt)

private fun NoteEntry.toDto() = NoteDto(title = title, body = body, updatedAt = updatedAt)

private fun ListItem.toDto() = ListItemDto(id = id, text = text, done = done)
