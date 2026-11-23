package dev.jude.server

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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
    fun `body stays inside the issue limit`() {
        val issue = parseIssue(bugArgs())
        assertTrue(renderIssueBody(issue, buildJsonObject { }, Instant.EPOCH).length < 20_000)
    }
}
