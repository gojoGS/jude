package dev.jude.server

import dev.jude.contracts.DeviceResult
import dev.jude.contracts.ToolOutcome
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class DeviceChannelTest {
    private fun args() = buildJsonObject { put("seconds", 30) }

    @Test
    fun `call fails fast when no phone is connected`() = runTest {
        val outcome = DeviceChannel().call("set_timer", args())
        assertFalse(outcome.ok)
        assertTrue(outcome.message.contains("not connected"), outcome.message)
    }

    @Test
    fun `call carries the tool envelope and resolves from the phone answer`() = runTest {
        val device = DeviceChannel()
        val connection = device.attach()
        var outcome: ToolOutcome? = null
        val job = launch { outcome = device.call("set_timer", args()) }

        val frame = withTimeout(1_000) { connection.frames.receive() } as DeviceFrame.Payload
        val wire = Json.parseToJsonElement(frame.json).jsonObject
        assertEquals("call", wire["type"]?.jsonPrimitive?.content)
        assertEquals("set_timer", wire["tool"]?.jsonPrimitive?.content)
        assertEquals("false", wire["confirm"]?.jsonPrimitive?.content)
        val callId = wire["callId"]?.jsonPrimitive?.contentOrNull ?: error("missing callId")

        assertTrue(
            device.complete(
                DeviceResult(
                    callId = callId,
                    ok = true,
                    message = "Timer set",
                    data = buildJsonObject { put("id", 7) },
                ),
            ),
        )
        job.join()
        val result = checkNotNull(outcome)
        assertTrue(result.ok, result.message)
        assertEquals("Timer set", result.message)
    }

    @Test
    fun `unanswered call times out with a failure`() = runTest {
        val device = DeviceChannel()
        device.attach()
        val outcome = device.call("control_torch", buildJsonObject { })
        assertFalse(outcome.ok)
        assertTrue(outcome.message.contains("did not answer"), outcome.message)
    }

    @Test
    fun `reattach fails the calls of the previous connection`() = runTest {
        val device = DeviceChannel()
        device.attach()
        var outcome: ToolOutcome? = null
        val job = launch { outcome = device.call("set_volume", buildJsonObject { }) }
        runCurrent()

        device.attach()
        job.join()
        val result = checkNotNull(outcome)
        assertFalse(result.ok)
        assertTrue(result.message.contains("reconnected"), result.message)
    }

    @Test
    fun `disconnect fails the calls of that connection`() = runTest {
        val device = DeviceChannel()
        val connection = device.attach()
        var outcome: ToolOutcome? = null
        val job = launch { outcome = device.call("open_app", buildJsonObject { }) }
        runCurrent()

        device.detach(connection)
        job.join()
        val result = checkNotNull(outcome)
        assertFalse(result.ok)
        assertTrue(result.message.contains("disconnected"), result.message)
        assertFalse(device.connected)
    }

    @Test
    fun `unknown result ids are rejected`() {
        assertFalse(DeviceChannel().complete(DeviceResult(callId = "nope")))
    }
}
