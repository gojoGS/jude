package dev.jude.assistant

import dev.jude.assistant.actions.ToolPayloads
import dev.jude.contracts.DeviceCallFrame
import dev.jude.contracts.JudeJson
import dev.jude.contracts.OpenUrlArgs
import dev.jude.contracts.OpenUrlResult
import dev.jude.contracts.SetTimerArgs
import dev.jude.contracts.TimerResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The tool shapes themselves are covered by the contract's own tests. What is tested here is the
 * bridge: the device channel hands the app decoded JSON values and the app must decode them with
 * the shared serializers without throwing on anything the wire can carry.
 */
class ToolPayloadsTest {

    private fun json(raw: String): JsonObject = JudeJson.parseToJsonElement(raw).jsonObject

    @Test
    fun `args decode through the shared contract`() {
        val args = ToolPayloads.args("set_timer", json("""{"seconds":90,"label":"tea"}"""))
        assertEquals(SetTimerArgs(seconds = 90, label = "tea"), args)
    }

    @Test
    fun `args fall back to defaults when fields are missing`() {
        assertEquals(SetTimerArgs(), ToolPayloads.args("set_timer", json("{}")))
    }

    @Test
    fun `args survive wrong types without throwing`() {
        assertNull(ToolPayloads.args("set_timer", json("""{"seconds":"ninety"}""")))
        assertNull(ToolPayloads.args("set_timer", json("""{"seconds":{"nested":true}}""")))
    }

    @Test
    fun `unknown tool stays unknown`() {
        assertNull(ToolPayloads.args("no_such_tool", json("{}")))
        assertNull(ToolPayloads.result("no_such_tool", json("{}")))
    }

    @Test
    fun `encoded args keep the wire keys`() {
        val json = ToolPayloads.encodeArgs(OpenUrlArgs(url = "https://example.com"))
        assertEquals("https://example.com", json["url"]?.jsonPrimitive?.content)
        assertEquals(OpenUrlArgs(url = "https://example.com"), ToolPayloads.args("open_url", json))
    }

    @Test
    fun `result decodes and re-encodes`() {
        val raw = json("""{"id":7,"kind":"timer","triggerAt":1000,"exact":true}""")
        val result = ToolPayloads.result("set_timer", raw)
        assertEquals(TimerResult(id = 7, kind = "timer", triggerAt = 1000, exact = true), result)

        val encoded = ToolPayloads.encodeResult(OpenUrlResult(url = "https://example.com"))
        assertEquals("https://example.com", encoded["url"]?.jsonPrimitive?.content)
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
        assertEquals(5, call.args["seconds"]?.jsonPrimitive?.content?.toInt())
    }
}
