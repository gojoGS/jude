package dev.jude.server

import dev.jude.contracts.TurnEvent
import dev.jude.contracts.UsageStats
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.util.concurrent.ConcurrentHashMap

/** Terminal state of a turn; [RUNNING] until a terminal frame arrives. */
enum class TurnStatus { RUNNING, DONE, FAILED, CANCELLED }

/**
 * One in-flight chat turn. Everything that writes to the phone goes through [mutex], so the event
 * coroutine and a cancel request can never interleave a delta with a terminal frame.
 */
class Turn(
    val conversationId: String,
    val sessionID: String,
    /** The paired device whose chat started this turn; null for the bootstrap token. */
    val deviceId: String? = null,
    /** Reads the usage of this turn from OpenCode; null when the runtime cannot report it. */
    private val usageReader: (suspend () -> UsageStats?)? = null,
    /** Persists the usage before the terminal frame is written. */
    private val usageSink: (suspend (UsageStats) -> Unit)? = null,
    /** Wall clock for the idle deadline; tests pass the virtual-time scheduler. */
    private val clock: () -> Long = System::currentTimeMillis,
    private val sink: suspend (TurnEvent) -> Unit,
) {
    private val mutex = Mutex()
    private val textBuilder = StringBuilder()
    private val cards = mutableListOf<dev.jude.contracts.Card>()

    @Volatile
    private var lastActivity = clock()

    @Volatile
    private var usage: UsageStats? = null

    @Volatile
    var status: TurnStatus = TurnStatus.RUNNING
        private set

    /** Tool call id -> the running call, for calls currently running in this turn. */
    private val activeTools = LinkedHashMap<String, ActiveTool>()

    private data class ActiveTool(val name: String, val input: JsonObject?)

    /** Completed by the terminal frame, or by the idle timeout in the route. */
    val done = CompletableDeferred<Unit>()

    private var closed = false

    @Volatile
    var finished = false
        private set

    suspend fun delta(text: String) {
        mutex.withLock {
            if (closed) return@withLock
            lastActivity = clock()
            textBuilder.append(text)
            sink(TurnEvent.Delta(text))
        }
    }

    suspend fun finish(event: TurnEvent) {
        mutex.withLock {
            if (closed) return@withLock
            lastActivity = clock()
            status = when (event) {
                is TurnEvent.Done -> TurnStatus.DONE
                is TurnEvent.Failed -> TurnStatus.FAILED
                is TurnEvent.Cancelled -> TurnStatus.CANCELLED
                else -> TurnStatus.RUNNING
            }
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
            lastActivity = clock()
            sink(event)
        }
    }

    /**
     * Waits for the turn to finish, giving up only after [idleMs] with no event. Deltas, tool
     * status changes, and terminal frames all count as activity, so a long but progressing turn
     * is not cut off by a total wall-clock budget.
     */
    suspend fun awaitDoneOrIdle(idleMs: Long): Boolean {
        while (true) {
            if (done.isCompleted) return true
            val remaining = idleMs - (clock() - lastActivity)
            if (remaining <= 0) return false
            // Re-check periodically so a delta can push the deadline out from under the wait.
            if (withTimeoutOrNull(minOf(remaining, 1_000)) { done.await() } != null) return true
        }
    }

    /**
     * Announces a running tool by its raw OpenCode name. Tool events do not carry the name on
     * completion, so the call id is remembered until [toolSucceeded] or [toolFailed].
     */
    suspend fun toolStarted(callId: String?, name: String, input: JsonObject? = null) {
        mutex.withLock {
            if (closed) return@withLock
            lastActivity = clock()
            if (!callId.isNullOrBlank()) activeTools[callId] = ActiveTool(name, input)
            sink(TurnEvent.Tool(name, TurnEvent.Tool.RUNNING))
        }
    }

    /**
     * A tool completed with an outcome. Google Workspace writes also become an action-history
     * entry on the phone, because they change something without any phone tool running.
     */
    suspend fun toolFinished(callId: String?, ok: Boolean) {
        mutex.withLock {
            if (closed) return@withLock
            lastActivity = clock()
            val tool = activeTools.remove(callId) ?: return@withLock
            if (activeTools.isEmpty()) sink(TurnEvent.Tool(tool.name, TurnEvent.Tool.FINISHED))
            if (GoogleWrites.isWrite(tool.name)) {
                sink(
                    TurnEvent.ActionLog(
                        tool = tool.name,
                        summary = GoogleWrites.summary(tool.name, tool.input, ok),
                        ok = ok,
                    ),
                )
            }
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
        mutex.withLock {
            if (closed) return@withLock
            lastActivity = clock()
            cards += card
            sink(TurnEvent.CardEvent(card))
        }
    }

    /** One queued memory suggestion; the phone offers a tap-to-accept chip. Never spoken. */
    suspend fun memorySuggestion(id: Long, key: String, value: String) {
        send(TurnEvent.MemorySuggestion(id, key, value))
    }

    suspend fun text(): String = mutex.withLock { textBuilder.toString() }

    /** Presentation cards already streamed for this reply; used by the recovery archive. */
    suspend fun cards(): List<dev.jude.contracts.Card> = mutex.withLock { cards.toList() }

    fun usage(): UsageStats? = usage

    /**
     * Closes a successful turn. Usage is read before `done` so the phone can attach it to the
     * reply it is about to commit; a missing or failed reading never blocks the reply.
     */
    suspend fun succeed() {
        val usage = runCatching { usageReader?.invoke() }.getOrNull()
        if (usage != null && !usage.isEmpty()) {
            this.usage = usage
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

/**
 * All active turns, keyed by conversation. Turns are serialised globally: [claim] reserves the one
 * slot before a route does any session work, and [release] frees it when the turn ends. That is what
 * makes [soleTurn] unambiguous while OpenCode runs a tool call, because MCP calls carry no
 * conversation or device id of their own.
 */
class TurnRegistry(private val log: Logger = LoggerFactory.getLogger(TurnRegistry::class.java)) {
    private val turns = ConcurrentHashMap<String, Turn>()

    private val lock = Any()
    private var claimed = false

    val count: Int get() = turns.size

    /** Takes the single turn slot; false when a turn is already running or being prepared. */
    fun claim(): Boolean = synchronized(lock) {
        if (claimed || turns.isNotEmpty()) {
            false
        } else {
            claimed = true
            true
        }
    }

    fun release() = synchronized(lock) { claimed = false }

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
                    turn.toolStarted(
                        (data["id"] as? JsonPrimitive)?.content,
                        name,
                        data["input"] as? JsonObject,
                    )
                }
            }

            "session.tool.success" ->
                turn.toolFinished((data["id"] as? JsonPrimitive)?.content, ok = true)

            "session.tool.failed" ->
                turn.toolFinished((data["id"] as? JsonPrimitive)?.content, ok = false)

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
