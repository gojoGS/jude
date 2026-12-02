package dev.jude.server

import dev.jude.contracts.DeviceCallFrame
import dev.jude.contracts.DeviceResult
import dev.jude.contracts.JudeJson
import dev.jude.contracts.PhoneTools
import dev.jude.contracts.ToolOutcome
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** One frame queued for the phone's SSE stream. */
sealed interface DeviceFrame {
    /** A `data:` payload, already encoded as JSON. */
    data class Payload(val json: String) : DeviceFrame

    /** Keep-alive; the route turns this into an SSE comment. */
    data object Ping : DeviceFrame
}

/**
 * The channels to the paired phones. Each phone connects out to [attach] with its own identity, so
 * nothing has to listen on it and NAT/mobile data are irrelevant. Backend -> phone calls travel over
 * that device's stream; the phone answers with [complete].
 *
 * Connections are keyed by the device the bearer token belongs to. Two devices can be connected at
 * once without replacing each other, and a call is only ever delivered to the device it targets.
 */
class DeviceChannel(
    private val log: Logger = LoggerFactory.getLogger(DeviceChannel::class.java),
) {
    private class Pending(
        val tool: String,
        val deviceId: String,
        val answer: CompletableDeferred<DeviceResult>,
    )

    private val connections = ConcurrentHashMap<String, DeviceConnection>()
    private val pending = ConcurrentHashMap<String, Pending>()

    val connected: Boolean get() = connections.isNotEmpty()
    val pendingCount: Int get() = pending.size

    fun isConnected(deviceId: String): Boolean = connections.containsKey(deviceId)

    /** The one connected device, or null when none or several are connected. */
    fun onlyConnectedDeviceId(): String? = connections.keys.singleOrNull()

    /**
     * Replaces that device's previous connection and closes its stream. Another device's stream is
     * untouched.
     *
     * Pending calls survive the replacement. A confirmation is answered out of band by [complete],
     * so the sheet a replaced stream carried is still open on the phone and its answer must not be
     * thrown away. Phones reconnect routinely; that is not evidence that the device is gone.
     */
    fun attach(deviceId: String): DeviceConnection {
        val connection = DeviceConnection(Channel(Channel.UNLIMITED))
        val previous = connections.put(deviceId, connection)
        if (previous != null) {
            log.info("replacing previous device stream device={}", deviceId)
            previous.close()
        }
        log.info("device connected id={} device={}", connection.id, deviceId)
        return connection
    }

    fun detach(deviceId: String, connection: DeviceConnection) {
        if (connections.remove(deviceId, connection)) {
            log.info("device disconnected id={} device={}", connection.id, deviceId)
            connection.close()
            failPending(deviceId, "phone disconnected before answering")
        }
    }

    /**
     * Answers a pending call. False when the id is unknown (a stale or duplicated answer) or when
     * the result came from a device other than the one the call was sent to.
     */
    fun complete(deviceId: String, result: DeviceResult): Boolean {
        val call = pending[result.callId] ?: return false
        if (call.deviceId != deviceId) return false
        if (!pending.remove(result.callId, call)) return false
        call.answer.complete(result)
        return true
    }

    /**
     * Sends one tool call to [deviceId] and waits for that phone's answer. Confirmation sheets are
     * answered by a person, so they get the phone's own budget instead of the short tool timeout.
     */
    suspend fun call(deviceId: String, tool: String, args: JsonObject): ToolOutcome {
        val connection = connections[deviceId]
            ?: return ToolOutcome.notConnected()

        val confirm = PhoneTools.all.firstOrNull { it.name == tool }?.confirm == true ||
            tool == "request_confirmation"
        val timeoutMs = if (confirm) CONFIRM_TIMEOUT_MS else CALL_TIMEOUT_MS
        val callId = UUID.randomUUID().toString()
        val entry = Pending(tool, deviceId, CompletableDeferred())
        pending[callId] = entry
        log.info("device call {} confirm={} id={} device={}", tool, confirm, callId, deviceId)

        if (!connection.offer(callFrame(callId, tool, args, confirm))) {
            pending.remove(callId, entry)
            return ToolOutcome(false, "Phone connection is not writable.")
        }

        val answer = withTimeoutOrNull(timeoutMs) { entry.answer.await() }
        pending.remove(callId, entry)
        if (answer == null) {
            return ToolOutcome(false, "Phone did not answer $tool within ${timeoutMs / 1000} seconds.")
        }
        return ToolOutcome(answer.ok, answer.message, answer.data)
    }

    private fun callFrame(callId: String, tool: String, args: JsonObject, confirm: Boolean): DeviceFrame =
        DeviceFrame.Payload(
            JudeJson.encodeToString(
                DeviceCallFrame(callId = callId, tool = tool, args = args, confirm = confirm),
            ),
        )

    private fun failPending(deviceId: String, reason: String) {
        for ((callId, call) in pending) {
            if (call.deviceId != deviceId) continue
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
