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
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class DeviceChannelTest {
    private fun args() = buildJsonObject { put("seconds", 30) }

    private suspend fun callId(connection: DeviceConnection, tool: String): String {
        val frame = withTimeout(1_000) { connection.frames.receive() } as DeviceFrame.Payload
        val wire = Json.parseToJsonElement(frame.json).jsonObject
        assertEquals(tool, wire["tool"]?.jsonPrimitive?.content)
        return wire["callId"]?.jsonPrimitive?.contentOrNull ?: error("missing callId")
    }

    @Test
    fun `call fails fast when the target phone is not connected`() = runTest {
        val outcome = DeviceChannel().call(PHONE, "set_timer", args())
        assertFalse(outcome.ok)
        assertTrue(outcome.message.contains("not connected"), outcome.message)
    }

    @Test
    fun `call carries the tool envelope and resolves from the phone answer`() = runTest {
        val device = DeviceChannel()
        val connection = device.attach(PHONE)
        var outcome: ToolOutcome? = null
        val job = launch { outcome = device.call(PHONE, "set_timer", args()) }

        val frame = withTimeout(1_000) { connection.frames.receive() } as DeviceFrame.Payload
        val wire = Json.parseToJsonElement(frame.json).jsonObject
        assertEquals("call", wire["type"]?.jsonPrimitive?.content)
        assertEquals("set_timer", wire["tool"]?.jsonPrimitive?.content)
        assertEquals("false", wire["confirm"]?.jsonPrimitive?.content)
        val callId = wire["callId"]?.jsonPrimitive?.contentOrNull ?: error("missing callId")

        assertTrue(
            device.complete(
                PHONE,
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
        device.attach(PHONE)
        val outcome = device.call(PHONE, "control_torch", buildJsonObject { })
        assertFalse(outcome.ok)
        assertTrue(outcome.message.contains("did not answer"), outcome.message)
    }

    @Test
    fun `a pending call survives a reattach and its late answer is kept`() = runTest {
        val device = DeviceChannel()
        val first = device.attach(PHONE)
        var outcome: ToolOutcome? = null
        val job = launch { outcome = device.call(PHONE, "set_volume", buildJsonObject { }) }
        runCurrent()

        val callId = callId(first, "set_volume")

        // A reconnect replaces that device's stream; it must not discard the confirmation
        // that stream is still showing on the phone.
        device.attach(PHONE)
        device.detach(PHONE, first)
        runCurrent()
        assertNull(outcome)

        assertTrue(device.complete(PHONE, DeviceResult(callId, ok = true, message = "Volume set")))
        job.join()
        val result = checkNotNull(outcome)
        assertTrue(result.ok, result.message)
        assertEquals("Volume set", result.message)
    }

    @Test
    fun `a call is delivered to the target device only`() = runTest {
        val device = DeviceChannel()
        val phone = device.attach(PHONE)
        val tablet = device.attach(TABLET)
        var outcome: ToolOutcome? = null
        val job = launch { outcome = device.call(PHONE, "set_timer", args()) }
        runCurrent()

        val callId = callId(phone, "set_timer")
        assertTrue(tablet.frames.tryReceive().isFailure)

        assertTrue(device.complete(PHONE, DeviceResult(callId, ok = true, message = "Timer set")))
        job.join()
        assertTrue(checkNotNull(outcome).ok)
    }

    @Test
    fun `a result from another device is rejected`() = runTest {
        val device = DeviceChannel()
        val phone = device.attach(PHONE)
        device.attach(TABLET)
        var outcome: ToolOutcome? = null
        val job = launch { outcome = device.call(PHONE, "set_volume", buildJsonObject { }) }
        runCurrent()

        val callId = callId(phone, "set_volume")
        val result = DeviceResult(callId, ok = true, message = "Volume set")
        assertFalse(device.complete(TABLET, result))
        assertNull(outcome)

        assertTrue(device.complete(PHONE, result))
        job.join()
        assertEquals("Volume set", checkNotNull(outcome).message)
    }

    @Test
    fun `disconnect fails the calls of that device`() = runTest {
        val device = DeviceChannel()
        val connection = device.attach(PHONE)
        var outcome: ToolOutcome? = null
        val job = launch { outcome = device.call(PHONE, "open_app", buildJsonObject { }) }
        runCurrent()

        device.detach(PHONE, connection)
        job.join()
        val result = checkNotNull(outcome)
        assertFalse(result.ok)
        assertTrue(result.message.contains("disconnected"), result.message)
        assertFalse(device.connected)
    }

    @Test
    fun `only a sole connected device is reported`() {
        val device = DeviceChannel()
        assertNull(device.onlyConnectedDeviceId())
        device.attach(PHONE)
        assertEquals(PHONE, device.onlyConnectedDeviceId())
        val tablet = device.attach(TABLET)
        assertNull(device.onlyConnectedDeviceId())
        device.detach(TABLET, tablet)
        assertEquals(PHONE, device.onlyConnectedDeviceId())
    }

    @Test
    fun `unknown result ids are rejected`() {
        assertFalse(DeviceChannel().complete(PHONE, DeviceResult(callId = "nope")))
    }

    private companion object {
        const val PHONE = "phone-1"
        const val TABLET = "tablet-1"
    }
}
