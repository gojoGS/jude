package dev.jude.server

import dev.jude.contracts.ChatRequest
import dev.jude.contracts.ConversationRef
import dev.jude.contracts.ErrorBody
import dev.jude.contracts.JudeJson
import dev.jude.contracts.OkBody
import dev.jude.contracts.TurnEvent
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.call
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.response.respondTextWriter
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.slf4j.Logger
import org.slf4j.LoggerFactory

private val log: Logger = LoggerFactory.getLogger("jude.chat")

/** The one chat turn route and its cancel. Split from the main table for the size budget. */
internal fun Route.chatRoutes(app: AppContext) {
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

            !app.bridge.waitForTools() ->
                return@post call.respond(
                    HttpStatusCode.ServiceUnavailable,
                    ErrorBody("assistant tools are still starting"),
                )
        }

        if (!app.turns.claim()) {
            return@post call.respond(HttpStatusCode.Conflict, ErrorBody("turn already running"))
        }
        try {
            val handle = runCatching { app.sessions.ensure(conversationId) }.getOrElse { err ->
                if (err is CancellationException) throw err
                log.error("session create failed for conversation={}", conversationId, err)
                return@post call.respond(
                    HttpStatusCode.ServiceUnavailable,
                    ErrorBody("assistant session could not be created"),
                )
            }

            val deviceId = call.authenticatedDeviceId()
            val memoryBlock = memoryPromptBlock(app.database.memories())
            val instructionsBlock = instructionsPromptBlock(app.settings.instructions())
            val contextBlock = turnContextBlock(body.context)

            call.respondTextWriter(ContentType.Text.EventStream) {
                // Ktor surfaces a dropped phone as an IOException on the next write. Swallow
                // it and keep the turn registered: the archive watcher below still owns it.
                val detached = java.util.concurrent.atomic.AtomicBoolean(false)
                val sink: suspend (TurnEvent) -> Unit = { event ->
                    if (!detached.get()) {
                        try {
                            write("data: ${JudeJson.encodeToString(TurnEvent.serializer(), event)}\n\n")
                            flush()
                        } catch (
                            // The phone is gone; the turn itself is still useful.
                            disconnect: java.io.IOException,
                        ) {
                            detached.set(true)
                            log.info(
                                "client disconnected from conversation={}: {}",
                                conversationId,
                                disconnect.message,
                            )
                        }
                    }
                }
                val turnStartedAt = System.currentTimeMillis()
                val message = text.ifEmpty { "Please look at the attached file." }
                val requestId = body.requestId?.trim()?.takeIf { it.isNotEmpty() }
                fun turnFor(sessionID: String) = Turn(
                    conversationId = conversationId,
                    sessionID = sessionID,
                    deviceId = deviceId,
                    usageReader = { app.bridge.usage(sessionID, turnStartedAt) },
                    usageSink = { usage -> app.database.addUsage(conversationId, usage) },
                    sink = sink,
                )
                fun watch(turn: Turn): Job = app.scope.launch {
                    try {
                        val outcome = runCatching {
                            if (!turn.awaitDoneOrIdle(app.config.turnIdleTimeoutMs)) {
                                turn.finish(TurnEvent.Failed("turn timed out"))
                                runCatching { app.bridge.interrupt(turn.sessionID) }
                            }
                            if (turn.status == TurnStatus.DONE && requestId != null) {
                                archiveTurn(
                                    database = app.database,
                                    conversationId = conversationId,
                                    requestId = requestId,
                                    userText = message,
                                    reply = turn.text(),
                                    cards = turn.cards(),
                                    usage = turn.usage(),
                                )
                            }
                        }
                        outcome.exceptionOrNull()?.let { err ->
                            if (err is CancellationException) throw err
                            log.warn("turn archive failed for conversation={}: {}", conversationId, err.message)
                        }
                    } finally {
                        app.turns.remove(turn)
                    }
                }
                var turn = turnFor(handle.id)
                if (!app.turns.register(turn)) {
                    runCatching { sink(TurnEvent.Failed("turn already running")) }
                    return@respondTextWriter
                }
                var watcher = watch(turn)
                val promptText = composePrompt(
                    replyLanguageDirective(body.language),
                    contextBlock,
                    memoryBlock,
                    instructionsBlock,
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
                        watcher.cancel()
                        app.turns.remove(turn)
                        val recreated = runCatching { app.sessions.recreate(conversationId) }
                            .getOrElse { err ->
                                if (err is CancellationException) throw err
                                log.error("session recreate failed for conversation={}", conversationId, err)
                                runCatching {
                                    sink(TurnEvent.Failed("assistant session could not be recreated"))
                                }
                                return@respondTextWriter
                            }
                        turn = turnFor(recreated)
                        if (!app.turns.register(turn)) {
                            runCatching { sink(TurnEvent.Failed("turn already running")) }
                            return@respondTextWriter
                        }
                        watcher = watch(turn)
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
                    // The watcher owns the idle deadline and the archive; this just keeps the
                    // response open while the phone is still connected.
                    turn.done.await()
                } catch (disconnect: java.io.IOException) {
                    // The phone dropped mid-turn; the archive watcher keeps the turn alive.
                    log.info("client disconnected from conversation={}: {}", conversationId, disconnect.message)
                } finally {
                    // A detached turn is removed by its watcher after it finishes.
                    if (turn.done.isCompleted) app.turns.remove(turn)
                }
            }
        } finally {
            app.turns.release()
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
    }}
