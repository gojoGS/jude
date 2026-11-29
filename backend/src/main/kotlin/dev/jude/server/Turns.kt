package dev.jude.server

import dev.jude.contracts.TurnEvent
import dev.jude.contracts.UsageStats
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.util.concurrent.ConcurrentHashMap

/**
 * One in-flight chat turn. Everything that writes to the phone goes through [mutex], so the event
 * coroutine and a cancel request can never interleave a delta with a terminal frame.
 */
class Turn(
    val conversationId: String,
    val sessionID: String,
    /** Reads the usage of this turn from OpenCode; null when the runtime cannot report it. */
    private val usageReader: (suspend () -> UsageStats?)? = null,
    /** Persists the usage before the terminal frame is written. */
    private val usageSink: (suspend (UsageStats) -> Unit)? = null,
    private val sink: suspend (TurnEvent) -> Unit,
) {
    private val mutex = Mutex()
    private val textBuilder = StringBuilder()

    /** Tool call id -> raw OpenCode tool name, for calls currently running in this turn. */
    private val activeTools = LinkedHashMap<String, String>()

    /** Completed by the terminal frame, or by the idle timeout in the route. */
    val done = CompletableDeferred<Unit>()

    private var closed = false

    @Volatile
    var finished = false
        private set

    suspend fun delta(text: String) {
        mutex.withLock {
            if (closed) return@withLock
            textBuilder.append(text)
            sink(TurnEvent.Delta(text))
        }
    }

    suspend fun finish(event: TurnEvent) {
        mutex.withLock {
            if (closed) return@withLock
            sink(event)
            closed = true
            finished = true
        }
        done.complete(Unit)
    }

    /** Non-terminal frame, e.g. the `start` marker. */
    suspend fun send(event: TurnEvent) {
        mutex.withLock {
            if (closed) return@withLock
            sink(event)
        }
    }

    /**
     * Announces a running tool by its raw OpenCode name. Tool events do not carry the name on
     * completion, so the call id is remembered until [toolFinished].
     */
    suspend fun toolStarted(callId: String?, name: String) {
        mutex.withLock {
            if (closed) return@withLock
            if (!callId.isNullOrBlank()) activeTools[callId] = name
            sink(TurnEvent.Tool(name, TurnEvent.Tool.RUNNING))
        }
    }

    /**
     * Drops one running tool. The phone only returns to "Thinking" after the last parallel call,
     * otherwise a fast first result would hide a still-running second tool.
     */
    suspend fun toolFinished(callId: String?) {
        mutex.withLock {
            if (closed) return@withLock
            val name = activeTools.remove(callId) ?: return@withLock
            if (activeTools.isEmpty()) sink(TurnEvent.Tool(name, TurnEvent.Tool.FINISHED))
        }
    }

    /** One chip for an earlier conversation the agent recalled; never spoken. */
    suspend fun recall(hit: Database.ConversationHit) {
        send(
            TurnEvent.Recall(
                conversationId = hit.conversationId,
                title = hit.title,
                updatedAt = hit.updatedAt,
                snippet = hit.snippet,
            ),
        )
    }

    /**
     * A structured card for the reply being composed. Never spoken; the text stream stays the
     * answer. Sent as a non-terminal frame so it can arrive before, during, or after the deltas.
     */
    suspend fun card(card: dev.jude.contracts.Card) {
        send(TurnEvent.CardEvent(card))
    }

    suspend fun text(): String = mutex.withLock { textBuilder.toString() }

    /**
     * Closes a successful turn. Usage is read before `done` so the phone can attach it to the
     * reply it is about to commit; a missing or failed reading never blocks the reply.
     */
    suspend fun succeed() {
        val usage = runCatching { usageReader?.invoke() }.getOrNull()
        if (usage != null && !usage.isEmpty()) {
            runCatching { usageSink?.invoke(usage) }
            send(
                TurnEvent.Usage(
                    costUsd = usage.costUsd,
                    inputTokens = usage.inputTokens,
                    outputTokens = usage.outputTokens,
                    cachedInputTokens = usage.cachedInputTokens,
                ),
            )
        }
        finish(TurnEvent.Done(text()))
    }
}

/** All active turns, keyed by conversation. An event is routed by OpenCode session id. */
class TurnRegistry(private val log: Logger = LoggerFactory.getLogger(TurnRegistry::class.java)) {
    private val turns = ConcurrentHashMap<String, Turn>()

    val count: Int get() = turns.size

    fun find(conversationId: String): Turn? = turns.get(conversationId)

    /**
     * The turn a tool call belongs to, when there is exactly one. MCP tool calls carry no
     * conversation id, so with zero or several turns in flight the origin is unknown and callers
     * fall back to the unattributed path.
     */
    fun soleTurn(): Turn? = turns.values.singleOrNull()

    fun register(turn: Turn): Boolean = turns.putIfAbsent(turn.conversationId, turn) == null

    fun remove(turn: Turn) {
        turns.remove(turn.conversationId, turn)
    }

    suspend fun onEvent(type: String, data: JsonObject) {
        val sessionID = (data["sessionID"] as? JsonPrimitive)?.content ?: return
        val turn = turns.values.firstOrNull { it.sessionID == sessionID } ?: return
        when (type) {
            "session.text.delta" ->
                (data["delta"] as? JsonPrimitive)?.content
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { turn.delta(it) }

            "session.tool.input.started" -> {
                val name = (data["name"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }
                if (name != null) {
                    turn.toolStarted((data["id"] as? JsonPrimitive)?.content, name)
                }
            }

            "session.tool.success", "session.tool.failed" ->
                turn.toolFinished((data["id"] as? JsonPrimitive)?.content)

            "session.execution.succeeded" ->
                turn.succeed()

            "session.execution.failed" -> {
                val message = ((data["error"] as? JsonObject)?.get("message") as? JsonPrimitive)?.content
                    ?: "agent execution failed"
                turn.finish(TurnEvent.Failed(message, turn.text()))
            }

            "session.execution.interrupted" ->
                turn.finish(TurnEvent.Cancelled(turn.text()))

            else -> log.trace("ignoring event {}", type)
        }
    }
}
