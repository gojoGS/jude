package dev.jude.server

import dev.jude.contracts.DeviceResult
import dev.jude.contracts.PhoneTools
import dev.jude.contracts.ToolOutcome
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

/** One frame queued for the phone's SSE stream. */
sealed interface DeviceFrame {
    /** A `data:` payload, already encoded as JSON. */
    data class Payload(val json: String) : DeviceFrame

    /** Keep-alive; the route turns this into an SSE comment. */
    data object Ping : DeviceFrame
}

/**
 * The only channel to the phone. The phone connects out to [attach], so nothing has to listen on it
 * and NAT/mobile data are irrelevant. Backend -> phone calls travel over that stream; the phone
 * answers with [complete].
 */
class DeviceChannel(
    private val log: Logger = LoggerFactory.getLogger(DeviceChannel::class.java),
) {
    private class Pending(val tool: String, val answer: CompletableDeferred<DeviceResult>)

    private val current = AtomicReference<DeviceConnection?>(null)
    private val pending = ConcurrentHashMap<String, Pending>()

    val connected: Boolean get() = current.get() != null
    val pendingCount: Int get() = pending.size

    /**
     * Replaces any previous connection. The phone's foreground service normally holds one long-lived
     * stream; a second one means the old socket is dead, so its unanswered calls are failed instead of
     * waiting for the timeout.
     */
    fun attach(): DeviceConnection {
        val connection = DeviceConnection(Channel(Channel.UNLIMITED))
        val previous = current.getAndSet(connection)
        if (previous != null) {
            log.info("replacing previous device stream")
            previous.close()
            failPending("phone reconnected before answering")
        }
        log.info("device connected id={}", connection.id)
        return connection
    }

    fun detach(connection: DeviceConnection) {
        if (current.compareAndSet(connection, null)) {
            log.info("device disconnected id={}", connection.id)
            connection.close()
            failPending("phone disconnected before answering")
        }
    }

    /** Answers a pending call; false when the id is unknown (a stale or duplicated answer). */
    fun complete(result: DeviceResult): Boolean {
        val call = pending.remove(result.callId) ?: return false
        call.answer.complete(result)
        return true
    }

    /**
     * Sends one tool call and waits for the phone's answer. Confirmation sheets are answered by a
     * person, so they get the phone's own budget instead of the short tool timeout.
     */
    suspend fun call(tool: String, args: JsonObject): ToolOutcome {
        val connection = current.get()
            ?: return ToolOutcome.notConnected()

        val confirm = PhoneTools.all.firstOrNull { it.name == tool }?.confirm == true ||
            tool == "request_confirmation"
        val timeoutMs = if (confirm) CONFIRM_TIMEOUT_MS else CALL_TIMEOUT_MS
        val callId = UUID.randomUUID().toString()
        val entry = Pending(tool, CompletableDeferred())
        pending[callId] = entry
        log.info("device call {} confirm={} id={}", tool, confirm, callId)

        if (!connection.offer(callFrame(callId, tool, args, confirm))) {
            pending.remove(callId)
            return ToolOutcome(false, "Phone connection is not writable.")
        }

        val answer = withTimeoutOrNull(timeoutMs) { entry.answer.await() }
        pending.remove(callId)
        if (answer == null) {
            return ToolOutcome(false, "Phone did not answer $tool within ${timeoutMs / 1000} seconds.")
        }
        return ToolOutcome(answer.ok, answer.message, answer.data)
    }

    private fun callFrame(callId: String, tool: String, args: JsonObject, confirm: Boolean): DeviceFrame =
        DeviceFrame.Payload(
            buildJsonObject {
                put("type", "call")
                put("callId", callId)
                put("tool", tool)
                put("args", args)
                put("confirm", confirm)
            }.toString(),
        )

    private fun failPending(reason: String) {
        for ((callId, call) in pending) {
            if (pending.remove(callId, call)) {
                call.answer.complete(DeviceResult(callId = callId, ok = false, message = reason))
            }
        }
    }

    companion object {
        const val CALL_TIMEOUT_MS = 8_000L
        const val CONFIRM_TIMEOUT_MS = 125_000L
    }
}

/** Handle for one connected phone. The route drains [frames]; nobody else writes to it. */
class DeviceConnection internal constructor(private val outgoing: Channel<DeviceFrame>) {
    val id: String = UUID.randomUUID().toString()
    val frames: Channel<DeviceFrame> = outgoing

    internal fun offer(frame: DeviceFrame): Boolean = outgoing.trySend(frame).isSuccess

    internal fun close() = outgoing.close()
}
