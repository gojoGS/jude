package dev.jude.assistant

import dev.jude.contracts.DeviceCallFrame
import dev.jude.contracts.JudeJson
import dev.jude.contracts.OpenUrlArgs
import dev.jude.contracts.OpenUrlResult
import dev.jude.contracts.SetTimerArgs
import dev.jude.contracts.TimerResult
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The tool shapes themselves are covered by the contract's own tests. What is tested here is the
 * bridge: the device channel hands the app `org.json` values and the app must decode them with the
 * shared serializers without throwing on anything the wire can carry.
 */
class ToolPayloadsTest {

    @Test
    fun `args decode through the shared contract`() {
        val args = ToolPayloads.args("set_timer", JSONObject("""{"seconds":90,"label":"tea"}"""))
        assertEquals(SetTimerArgs(seconds = 90, label = "tea"), args)
    }

    @Test
    fun `args fall back to defaults when fields are missing`() {
        assertEquals(SetTimerArgs(), ToolPayloads.args("set_timer", JSONObject("{}")))
    }

    @Test
    fun `args survive wrong types without throwing`() {
        assertNull(ToolPayloads.args("set_timer", JSONObject("""{"seconds":"ninety"}""")))
        assertNull(ToolPayloads.args("set_timer", JSONObject("""{"seconds":{"nested":true}}""")))
    }

    @Test
    fun `unknown tool stays unknown`() {
        assertNull(ToolPayloads.args("no_such_tool", JSONObject("{}")))
        assertNull(ToolPayloads.result("no_such_tool", JSONObject("{}")))
    }

    @Test
    fun `encoded args keep the wire keys`() {
        val json = ToolPayloads.encodeArgs(OpenUrlArgs(url = "https://example.com"))
        assertEquals("https://example.com", json.optString("url"))
        assertEquals(OpenUrlArgs(url = "https://example.com"), ToolPayloads.args("open_url", json))
    }

    @Test
    fun `result decodes and re-encodes`() {
        val raw = JSONObject("""{"id":7,"kind":"timer","triggerAt":1000,"exact":true}""")
        val result = ToolPayloads.result("set_timer", raw)
        assertEquals(TimerResult(id = 7, kind = "timer", triggerAt = 1000, exact = true), result)

        val encoded = ToolPayloads.encodeResult(OpenUrlResult(url = "https://example.com"))
        assertEquals("https://example.com", encoded.optString("url"))
    }

    @Test
    fun `missing result data stays null`() {
        assertNull(ToolPayloads.result("set_timer", null))
    }

    @Test
    fun `call envelope decodes defensively`() {
        val hello = JudeJson.decodeFromString(DeviceCallFrame.serializer(), """{"type":"hello"}""")
        assertEquals(DeviceCallFrame.HELLO, hello.type)
        assertEquals("", hello.callId)
        assertTrue(hello.args.isEmpty())

        val call = JudeJson.decodeFromString(
            DeviceCallFrame.serializer(),
            """{"type":"call","callId":"c1","tool":"set_timer","args":{"seconds":5},"confirm":true}""",
        )
        assertEquals("c1", call.callId)
        assertEquals("set_timer", call.tool)
        assertTrue(call.confirm)
        assertEquals(5, call.args["seconds"]?.let { it.toString().toInt() })
    }
}
