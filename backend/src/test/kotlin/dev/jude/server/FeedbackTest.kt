package dev.jude.server

import dev.jude.contracts.ConfirmationResult
import dev.jude.contracts.DeviceResult
import dev.jude.contracts.ToolOutcome
import dev.jude.contracts.ToolWire
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FeedbackTest {
    private fun bugArgs() = buildJsonObject {
        put("kind", "bug")
        put("title", "Timer stops when the screen turns off")
        put("summary", "The countdown stops as soon as the display sleeps.")
        put("area", "timers")
        put("steps", "1. Start a timer\n2. Turn the screen off\n3. Wait")
        put("expected", "The timer fires at zero.")
        put("actual", "Nothing happens.")
        put("frequency", "always")
        put("severity", "high")
    }

    @Test
    fun `bug requires reproduction detail`() {
        val args = buildJsonObject {
            put("kind", "bug")
            put("title", "Timer stops")
            put("summary", "Timer never fires.")
            put("area", "timers")
        }
        val error = assertFailsWith<Invalid> { parseIssue(args) }
        assertTrue(error.message!!.contains("steps"), error.message)
    }

    @Test
    fun `feature parses optional alternatives`() {
        val args = buildJsonObject {
            put("kind", "feature")
            put("title", "Add a sleep timer")
            put("summary", "Fade playback out after a delay.")
            put("area", "spotify")
            put("proposal", "Let Jude pause Spotify after N minutes.")
            put("useCase", "Falling asleep to a podcast.")
            put("importance", "important")
        }
        val issue = parseIssue(args)
        assertEquals(Kind.Feature, issue.kind)
        assertNull(issue.alternatives)
        assertEquals("important", issue.importance)
    }

    @Test
    fun `enum values are enforced`() {
        val args = bugArgs().toMutableMap().apply {
            put("severity", kotlinx.serialization.json.JsonPrimitive("catastrophic"))
        }
        val error = assertFailsWith<Invalid> {
            parseIssue(kotlinx.serialization.json.JsonObject(args))
        }
        assertTrue(error.message!!.contains("severity"), error.message)
    }

    @Test
    fun `body carries sections and environment`() {
        val issue = parseIssue(bugArgs())
        val body = renderIssueBody(
            issue,
            buildJsonObject {
                put("device", "Redmi 12")
                put("androidVersion", "15")
                put("sdkInt", "35")
                put("appVersion", "0.1.0")
                put("appVersionCode", "1")
                put("locale", "hu-HU")
            },
            Instant.parse("2026-11-23T10:00:00Z"),
        )
        assertTrue(body.contains("## Steps to reproduce"))
        assertTrue(body.contains("## Severity"))
        assertTrue(body.contains("- Device: Redmi 12"))
        assertTrue(body.contains("- Android: 15 (API 35)"))
        assertTrue(body.contains("- Reported: 2026-11-23T10:00:00Z"))
    }

    @Test
    fun `body carries the conversation that produced the report`() {
        val body = renderIssueBody(
            parseIssue(bugArgs()),
            buildJsonObject { },
            Instant.EPOCH,
            conversationId = CONVERSATION,
        )
        assertTrue(body.contains("- Conversation: $CONVERSATION"), body)
    }

    @Test
    fun `body stays inside the issue limit`() {
        val issue = parseIssue(bugArgs())
        assertTrue(renderIssueBody(issue, buildJsonObject { }, Instant.EPOCH).length < 20_000)
    }

    @Test
    fun `feature confirmation is a structured form`() {
        val issue = parseIssue(
            buildJsonObject {
                put("kind", "feature")
                put("title", "Add a sleep timer")
                put("summary", "Fade playback out after a delay.")
                put("area", "spotify")
                put("proposal", "Let Jude pause Spotify after N minutes.")
                put("useCase", "Falling asleep to a podcast.")
                put("alternatives", "Pause it by hand.")
                put("importance", "important")
                put("context", "Used at night.")
            },
        )
        val prompt = confirmationPrompt(issue)
        assertEquals("Add a sleep timer", prompt["title"]?.jsonPrimitive?.content)
        assertEquals("Feature request", prompt["kind"]?.jsonPrimitive?.content)
        assertEquals("File issue", prompt["allowLabel"]?.jsonPrimitive?.content)
        val fields = prompt.fields()
        assertEquals("spotify", fields["Area"])
        assertEquals("Fade playback out after a delay.", fields["Problem"])
        assertEquals("Let Jude pause Spotify after N minutes.", fields["Proposal"])
        assertEquals("Falling asleep to a podcast.", fields["Use case"])
        assertEquals("Pause it by hand.", fields["Alternatives"])
        assertEquals("important", fields["Importance"])
        assertEquals("Used at night.", fields["Context"])
    }

    @Test
    fun `bug confirmation fits the phone field limit`() {
        val prompt = confirmationPrompt(parseIssue(bugArgs()))
        val fields = prompt.fields()
        assertEquals(7, fields.size)
        assertEquals("timers", fields["Area"])
        assertEquals("always", fields["Frequency"])
        assertEquals("high", fields["Severity"])
    }

    @Test
    fun `a failed confirmation prompt is not a decline`() = runTest {
        val device = DeviceChannel()
        val connection = device.attach(PHONE)
        val service = FeedbackService("gojoGS/jude", "token", device)
        var outcome: ToolOutcome? = null

        val job = launch { outcome = service.fileIssue(PHONE, CONVERSATION, bugArgs()) }
        answerDeviceStatus(device, connection)
        val callId = nextFrame(connection, "request_confirmation")
        device.complete(
            PHONE,
            DeviceResult(callId, ok = false, message = "Phone not connected."),
        )
        job.join()

        val result = checkNotNull(outcome)
        assertFalse(result.ok)
        assertTrue(result.message.contains("Could not ask for confirmation"))
        assertEquals("true", (result.data as JsonObject)["failed"]?.jsonPrimitive?.content)
        assertEquals(
            CONVERSATION,
            (result.data as JsonObject)["conversationId"]?.jsonPrimitive?.content,
        )
    }

    @Test
    fun `a cancelled sheet is reported as a decline`() = runTest {
        val device = DeviceChannel()
        val connection = device.attach(PHONE)
        val service = FeedbackService("gojoGS/jude", "token", device)
        var outcome: ToolOutcome? = null

        val job = launch { outcome = service.fileIssue(PHONE, CONVERSATION, bugArgs()) }
        answerDeviceStatus(device, connection)
        val callId = nextFrame(connection, "request_confirmation")
        device.complete(
            PHONE,
            DeviceResult(
                callId,
                ok = true,
                message = "The user declined the bug report.",
                data = ToolWire.encodeResult(
                    ConfirmationResult(allowed = false, declined = true),
                ),
            ),
        )
        job.join()

        val result = checkNotNull(outcome)
        assertFalse(result.ok)
        assertTrue(result.message.contains("did not allow"))
        assertEquals("true", (result.data as JsonObject)["declined"]?.jsonPrimitive?.content)
        assertEquals(
            CONVERSATION,
            (result.data as JsonObject)["conversationId"]?.jsonPrimitive?.content,
        )
    }

    @Test
    fun `a sheet that timed out is not reported as a decline`() = runTest {
        val device = DeviceChannel()
        val connection = device.attach(PHONE)
        val service = FeedbackService("gojoGS/jude", "token", device)
        var outcome: ToolOutcome? = null

        val job = launch { outcome = service.fileIssue(PHONE, CONVERSATION, bugArgs()) }
        answerDeviceStatus(device, connection)
        val callId = nextFrame(connection, "request_confirmation")
        device.complete(
            PHONE,
            DeviceResult(
                callId,
                ok = true,
                message = "The user did not answer the bug report.",
                data = ToolWire.encodeResult(
                    ConfirmationResult(allowed = false, declined = false),
                ),
            ),
        )
        job.join()

        val result = checkNotNull(outcome)
        assertFalse(result.ok)
        assertTrue(result.message.contains("not answered"))
        assertEquals("false", (result.data as JsonObject)["declined"]?.jsonPrimitive?.content)
    }

    private suspend fun answerDeviceStatus(device: DeviceChannel, connection: DeviceConnection) {
        val callId = nextFrame(connection, "device_status")
        device.complete(
            PHONE,
            DeviceResult(
                callId,
                ok = true,
                data = buildJsonObject { put("device", "Pixel") },
            ),
        )
    }

    private suspend fun nextFrame(connection: DeviceConnection, tool: String): String {
        val frame = withTimeout(1_000) { connection.frames.receive() } as DeviceFrame.Payload
        val wire = Json.parseToJsonElement(frame.json).jsonObject
        assertEquals(tool, wire["tool"]?.jsonPrimitive?.content)
        return wire["callId"]?.jsonPrimitive?.contentOrNull ?: error("missing callId")
    }

    private fun JsonObject.fields(): Map<String, String> =
        (this["fields"] as JsonArray).associate {
            val field = it as JsonObject
            field["label"]?.jsonPrimitive?.content.orEmpty() to
                field["value"]?.jsonPrimitive?.content.orEmpty()
        }

    private companion object {
        const val PHONE = "phone-1"
        const val CONVERSATION = "conv-d0fb9d01"
    }
}
