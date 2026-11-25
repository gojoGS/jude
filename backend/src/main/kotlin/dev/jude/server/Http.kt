package dev.jude.server

import dev.jude.contracts.AttachmentPayload
import dev.jude.contracts.ChatRequest
import dev.jude.contracts.ConversationRef
import dev.jude.contracts.ConversationsResponse
import dev.jude.contracts.DeviceResult
import dev.jude.contracts.ErrorBody
import dev.jude.contracts.Health
import dev.jude.contracts.JudeJson
import dev.jude.contracts.ModelUpdate
import dev.jude.contracts.OkBody
import dev.jude.contracts.SnapshotAck
import dev.jude.contracts.SonioxKeyRequest
import dev.jude.contracts.StepsUpdate
import dev.jude.contracts.TurnEvent
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.createApplicationPlugin
import io.ktor.server.application.install
import io.ktor.server.auth.Authentication
import io.ktor.server.auth.UserIdPrincipal
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.bearer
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
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.routing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.slf4j.LoggerFactory
import org.slf4j.event.Level
import io.ktor.util.AttributeKey
import java.nio.file.Files
import java.security.MessageDigest
import java.util.UUID

private val startedAtKey = AttributeKey<Long>("jude.startedAt")

private const val DEVICE_HEARTBEAT_MS = 20_000L
private const val HelloFrame = """{"type":"hello","server":"jude-backend"}"""

/** Everything a route needs. Subsystems are added here as they land, not as globals. */
class AppContext(
    val config: ServerConfig,
    val database: Database,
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
) {
    suspend fun health(): Health = readiness.snapshot(
        version = Version,
        conversations = database.conversationCount(),
        feedbackConfigured = config.githubToken != null,
        phone = device.connected,
        pendingCalls = device.pendingCount,
    )

    companion object {
        const val Version = "2.0.0-dev"
    }
}

private fun constantTimeEquals(a: String, b: String): Boolean =
    MessageDigest.isEqual(a.toByteArray(Charsets.UTF_8), b.toByteArray(Charsets.UTF_8))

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
                if (constantTimeEquals(credential.token, token)) UserIdPrincipal("phone") else null
            }
        }
    }

    routing {
        // Unauthenticated: liveness and readiness, nothing else.
        get("/health") {
            call.respond(HttpStatusCode.OK, app.health())
        }

        authenticate("phone") {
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
                        write("data: $HelloFrame\n\n")
                        flush()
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
                    } catch (io: java.io.IOException) {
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

                val sessionID = try {
                    app.sessions.ensure(conversationId)
                } catch (err: Exception) {
                    log.error("session create failed for conversation={}", conversationId, err)
                    return@post call.respond(
                        HttpStatusCode.ServiceUnavailable,
                        ErrorBody("assistant session could not be created"),
                    )
                }

                val memoryBlock = memoryPromptBlock(app.database.memories())

                call.respondTextWriter(ContentType.Text.EventStream) {
                    val sink: suspend (TurnEvent) -> Unit = { event ->
                        write("data: ${JudeJson.encodeToString(TurnEvent.serializer(), event)}\n\n")
                        flush()
                    }
                    val turnStartedAt = System.currentTimeMillis()
                    val turn = Turn(
                        conversationId = conversationId,
                        sessionID = sessionID,
                        usageReader = { app.bridge.usage(sessionID, turnStartedAt) },
                        usageSink = { usage -> app.database.addUsage(conversationId, usage) },
                        sink = sink,
                    )
                    if (!app.turns.register(turn)) {
                        runCatching { sink(TurnEvent.Failed("turn already running")) }
                        return@respondTextWriter
                    }
                    val message = text.ifEmpty { "Please look at the attached file." }
                    val promptText = composePrompt(replyLanguageDirective(body.language), memoryBlock, message)
                    try {
                        turn.send(TurnEvent.Start(sessionID))
                        val model = app.settings.model()
                        if (model != null && !app.bridge.switchModel(sessionID, model)) {
                            turn.finish(
                                TurnEvent.Failed(
                                    "model ${model.providerID}/${model.id} could not be applied",
                                ),
                            )
                            return@respondTextWriter
                        }
                        val prompt = app.bridge.prompt(sessionID, promptText, files)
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
                        log.info("client disconnected from conversation={}", conversationId)
                        runCatching { app.bridge.interrupt(sessionID) }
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
                } catch (err: Exception) {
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
