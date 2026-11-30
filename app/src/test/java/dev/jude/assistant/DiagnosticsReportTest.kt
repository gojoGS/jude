package dev.jude.assistant

import dev.jude.assistant.diagnostics.DiagnosticEvent
import dev.jude.assistant.diagnostics.DiagnosticLine
import dev.jude.assistant.diagnostics.DiagnosticsReport
import dev.jude.assistant.diagnostics.HealthJson
import dev.jude.assistant.diagnostics.HealthProbe
import dev.jude.assistant.diagnostics.HealthSnapshot
import dev.jude.assistant.diagnostics.formatDiagnosticsReport
import java.util.Locale
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test


class DiagnosticsReportTest {

    private val time: (Long) -> String = { millis ->
        java.text.SimpleDateFormat("HH:mm", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(java.util.Date(millis))
    }

    @Test
    fun `health parses every readiness flag`() {
        val health = HealthJson.parse(
            """
            {
              "ok": true,
              "version": "1.4.2",
              "opencode": true,
              "events": false,
              "tools": true,
              "phone": true,
              "workspace": false,
              "pendingCalls": 2,
              "conversations": 9
            }
            """.trimIndent(),
        )

        assertTrue(health.ok)
        assertEquals("1.4.2", health.version)
        assertTrue(health.opencode)
        assertFalse(health.events)
        assertTrue(health.tools)
        assertTrue(health.phone)
        assertFalse(health.workspace)
    }

    @Test
    fun `missing health flags read as false and workspace defaults to true`() {
        val health = HealthJson.parse("""{"ok": true, "version": "dev"}""")

        assertFalse(health.opencode)
        assertFalse(health.events)
        assertFalse(health.tools)
        assertTrue(health.workspace)
    }

    @Test
    fun `report names each section and the last events`() {
        val report = DiagnosticsReport(
            generatedAt = 0L,
            serverName = "Jude",
            backendUrl = "https://laptop.example:8443",
            device = "Pixel 9 · dev-1",
            health = HealthProbe(
                snapshot = HealthSnapshot(
                    ok = true,
                    version = "1.4.2",
                    opencode = true,
                    events = false,
                    tools = true,
                    phone = true,
                    workspace = true,
                ),
                latencyMs = 42L,
            ),
            healthError = null,
            model = "gpt-5",
            provider = "opencode-go",
            steps = 12,
            capabilities = listOf(
                DiagnosticLine("Notification access", "Granted"),
                DiagnosticLine("SMS", "Missing"),
            ),
            toolsEnabled = 24,
            toolsTotal = 31,
            reliability = listOf(
                DiagnosticLine("Battery optimization", "Ready"),
                DiagnosticLine("Autostart", "Manual check"),
            ),
            selfTest = "No self-test has run.",
            events = listOf(
                DiagnosticEvent(at = 0L, message = "Backend reachable"),
                DiagnosticEvent(at = 60_000L, message = "Reminder fired: id=7 (timer)"),
            ),
        )

        val text = formatDiagnosticsReport(report, time)

        assertTrue(text.startsWith("Jude diagnostics report\n"))
        assertTrue(text.contains("Generated: 00:00"))
        assertTrue(text.contains("Server: Jude"))
        assertTrue(text.contains("Backend URL: https://laptop.example:8443"))
        assertTrue(text.contains("Paired device: Pixel 9 · dev-1"))
        assertTrue(text.contains("Health: OK in 42 ms"))
        assertTrue(text.contains("  opencode: yes"))
        assertTrue(text.contains("  events: no"))
        assertTrue(text.contains("  tools: yes"))
        assertTrue(text.contains("  version: 1.4.2"))
        assertTrue(text.contains("Model: gpt-5"))
        assertTrue(text.contains("Provider: opencode-go"))
        assertTrue(text.contains("Steps per turn: 12"))
        assertTrue(text.contains("Enabled tools: 24 of 31"))
        assertTrue(text.contains("  Notification access: Granted"))
        assertTrue(text.contains("  Autostart: Manual check"))
        assertTrue(text.contains("Self-test: No self-test has run."))
        assertTrue(text.contains("Events (last 2):"))
        assertTrue(text.contains("  00:01 Reminder fired: id=7 (timer)"))
    }

    @Test
    fun `report explains a failed health probe and an empty tool list`() {
        val report = DiagnosticsReport(
            generatedAt = 0L,
            serverName = "Jude (build config)",
            backendUrl = "http://192.168.1.10:8080",
            device = "Not paired",
            health = null,
            healthError = "backend HTTP 503",
            model = null,
            provider = null,
            steps = null,
            capabilities = emptyList(),
            toolsEnabled = 0,
            toolsTotal = 0,
            reliability = emptyList(),
            selfTest = "No self-test has run.",
            events = emptyList(),
        )

        val text = formatDiagnosticsReport(report, time)

        assertTrue(text.contains("Health: backend HTTP 503"))
        assertTrue(text.contains("Model: not reported"))
        assertTrue(text.contains("Steps per turn: default"))
        assertTrue(text.contains("Enabled tools: 0 of 0"))
        assertTrue(text.contains("Events: none recorded"))
        assertFalse(text.contains("undefined"))
    }

    @Test
    fun `report never carries the bearer token`() {
        // The token lives only in BackendConnection; the report model has no field for it. This
        // guards against someone adding the connection or a request builder to the formatter.
        val report = DiagnosticsReport(
            generatedAt = 0L,
            serverName = "Jude",
            backendUrl = "https://laptop.example",
            device = "This phone",
            health = null,
            healthError = "not paired",
            model = null,
            provider = null,
            steps = null,
            capabilities = emptyList(),
            toolsEnabled = 0,
            toolsTotal = 0,
            reliability = emptyList(),
            selfTest = "No self-test has run.",
            events = listOf(DiagnosticEvent(0L, "Backend reachable")),
        )

        val text = formatDiagnosticsReport(report, time).lowercase()

        assertFalse(text.contains("bearer"))
        assertFalse(text.contains("token="))
    }
}
