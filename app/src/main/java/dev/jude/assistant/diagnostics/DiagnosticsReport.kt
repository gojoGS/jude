package dev.jude.assistant.diagnostics

import org.json.JSONObject


/**
 * Typed `/health` payload. The conversation hint only needs reachability, but Diagnostics shows
 * the subsystem flags and the server version, so the body is parsed rather than discarded.
 */
data class HealthSnapshot(
    val ok: Boolean,
    val version: String,
    val opencode: Boolean,
    val events: Boolean,
    val tools: Boolean,
    val phone: Boolean,
    val workspace: Boolean,
)

/** A parsed health body plus the time the request took, measured by the client. */
data class HealthProbe(
    val snapshot: HealthSnapshot,
    val latencyMs: Long,
)

internal object HealthJson {

    fun parse(raw: String): HealthSnapshot {
        val root = JSONObject(raw)
        return HealthSnapshot(
            ok = root.optBoolean("ok", false),
            version = root.optString("version"),
            opencode = root.optBoolean("opencode", false),
            events = root.optBoolean("events", false),
            tools = root.optBoolean("tools", false),
            phone = root.optBoolean("phone", false),
            workspace = root.optBoolean("workspace", true),
        )
    }
}

/** One label/value pair in a checklist or status group. */
internal data class DiagnosticLine(val label: String, val value: String)

/** One persisted event-log line. */
internal data class DiagnosticEvent(val at: Long, val message: String)

/**
 * Everything the diagnostics screen and the copied report show. It deliberately holds no token:
 * only display values and typed health flags reach this model.
 */
internal data class DiagnosticsReport(
    val generatedAt: Long,
    val serverName: String,
    val backendUrl: String,
    val device: String,
    val health: HealthProbe?,
    val healthError: String?,
    val model: String?,
    val provider: String?,
    val steps: Int?,
    val capabilities: List<DiagnosticLine>,
    val toolsEnabled: Int,
    val toolsTotal: Int,
    val reliability: List<DiagnosticLine>,
    val selfTest: String,
    val events: List<DiagnosticEvent>,
)

private fun yesNo(value: Boolean): String = if (value) "yes" else "no"

/**
 * Plain-text report for the clipboard. [time] formats timestamps so the caller's locale applies
 * and tests can pin the output. No token, header, or request body is ever a field here.
 */
internal fun formatDiagnosticsReport(
    report: DiagnosticsReport,
    time: (Long) -> String,
): String = buildString {
    appendLine("Jude diagnostics report")
    appendLine("Generated: ${time(report.generatedAt)}")
    appendLine("Server: ${report.serverName}")
    appendLine("Backend URL: ${report.backendUrl}")
    appendLine("Paired device: ${report.device}")

    val health = report.health
    when {
        health != null -> {
            appendLine("Health: OK in ${health.latencyMs} ms")
            appendLine("  opencode: ${yesNo(health.snapshot.opencode)}")
            appendLine("  events: ${yesNo(health.snapshot.events)}")
            appendLine("  tools: ${yesNo(health.snapshot.tools)}")
            appendLine("  version: ${health.snapshot.version.ifBlank { "unknown" }}")
            appendLine("  phone: ${yesNo(health.snapshot.phone)}")
            appendLine("  workspace: ${yesNo(health.snapshot.workspace)}")
        }
        else -> appendLine("Health: ${report.healthError ?: "not checked"}")
    }

    appendLine("Model: ${report.model ?: "not reported"}")
    if (report.provider != null) appendLine("Provider: ${report.provider}")
    appendLine("Steps per turn: ${report.steps?.toString() ?: "default"}")
    appendLine("Enabled tools: ${report.toolsEnabled} of ${report.toolsTotal}")

    appendLine("Capabilities:")
    for (line in report.capabilities) appendLine("  ${line.label}: ${line.value}")

    appendLine("Background reliability:")
    for (line in report.reliability) appendLine("  ${line.label}: ${line.value}")
    appendLine("Self-test: ${report.selfTest}")

    if (report.events.isEmpty()) {
        appendLine("Events: none recorded")
    } else {
        appendLine("Events (last ${report.events.size}):")
        for (event in report.events) {
            appendLine("  ${time(event.at)} ${event.message}")
        }
    }
}
