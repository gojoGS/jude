package dev.jude.server

import dev.jude.contracts.TurnEvent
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
    private val sink: suspend (TurnEvent) -> Unit,
) {
    private val mutex = Mutex()
    private val textBuilder = StringBuilder()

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

    suspend fun text(): String = mutex.withLock { textBuilder.toString() }
}

/** All active turns, keyed by conversation. An event is routed by OpenCode session id. */
class TurnRegistry(private val log: Logger = LoggerFactory.getLogger(TurnRegistry::class.java)) {
    private val turns = ConcurrentHashMap<String, Turn>()

    val count: Int get() = turns.size

    fun find(conversationId: String): Turn? = turns[conversationId]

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

            "session.execution.succeeded" ->
                turn.finish(TurnEvent.Done(turn.text()))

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
