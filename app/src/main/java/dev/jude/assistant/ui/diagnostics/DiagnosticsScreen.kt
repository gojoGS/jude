package dev.jude.assistant.ui.diagnostics

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import dev.jude.assistant.R
import dev.jude.assistant.backend.McpCatalogEntryRow
import dev.jude.assistant.backend.McpCatalogRow
import dev.jude.assistant.diagnostics.DiagnosticEvent
import dev.jude.assistant.diagnostics.DiagnosticLine
import dev.jude.assistant.diagnostics.DiagnosticsReport
import dev.jude.assistant.diagnostics.HealthProbe
import dev.jude.assistant.diagnostics.HealthSnapshot
import dev.jude.assistant.ui.components.ActionButton
import dev.jude.assistant.ui.components.ActionEmphasis
import dev.jude.assistant.ui.components.ActionRow
import dev.jude.assistant.ui.components.ErrorState
import dev.jude.assistant.ui.components.InfoRow
import dev.jude.assistant.ui.components.JudeScreen
import dev.jude.assistant.ui.components.LoadingState
import dev.jude.assistant.ui.components.Paragraph
import dev.jude.assistant.ui.components.SectionLabel
import dev.jude.assistant.theme.JudeTheme as JudeThemeKind
import dev.jude.assistant.ui.theme.JudeTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun DiagnosticsScreen(
    state: DiagnosticsUiState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onCopyReport: (DiagnosticsReport) -> Unit,
) {
    JudeScreen(title = stringResource(R.string.diagnostics_title), onBack = onBack) {
        when (state) {
            DiagnosticsUiState.Loading -> LoadingState(stringResource(R.string.diagnostics_loading))

            is DiagnosticsUiState.Failed -> ErrorState(
                title = stringResource(R.string.diagnostics_failed_title),
                subtitle = state.message.ifBlank { stringResource(R.string.diagnostics_no_answer) },
                retryLabel = stringResource(R.string.diagnostics_retry),
                onRetry = onRetry,
            )

            is DiagnosticsUiState.Ready -> DiagnosticsReady(
                state = state,
                onRetry = onRetry,
                onCopyReport = onCopyReport,
            )
        }
    }
}

@Composable
private fun DiagnosticsReady(
    state: DiagnosticsUiState.Ready,
    onRetry: () -> Unit,
    onCopyReport: (DiagnosticsReport) -> Unit,
) {
    val snapshot = state.snapshot
    val notPaired = stringResource(R.string.diagnostics_not_paired)
    val report = buildReport(state)

    SectionLabel(stringResource(R.string.section_report))
    ActionButton(
        label = stringResource(R.string.diagnostics_copy),
        onClick = {
            onCopyReport(report.copy(generatedAt = System.currentTimeMillis()))
        },
    )
    ActionButton(
        label = stringResource(R.string.diagnostics_refresh),
        onClick = onRetry,
        emphasis = ActionEmphasis.Primary,
    )

    SectionLabel(stringResource(R.string.section_backend_status))
    InfoRow(
        title = stringResource(R.string.diagnostics_server),
        subtitle = snapshot.serverName ?: notPaired,
    )
    InfoRow(
        title = stringResource(R.string.diagnostics_backend_url),
        subtitle = snapshot.backendUrl.ifBlank { notPaired },
    )
    InfoRow(
        title = stringResource(R.string.diagnostics_device),
        subtitle = snapshot.device ?: notPaired,
    )
    InfoRow(
        title = stringResource(R.string.diagnostics_health_title),
        subtitle = healthSubtitle(state),
    )

    SectionLabel(stringResource(R.string.section_assistant_status))
    InfoRow(
        title = stringResource(R.string.diagnostics_model),
        subtitle = modelText(state),
    )
    InfoRow(
        title = stringResource(R.string.diagnostics_steps),
        subtitle = state.steps?.toString() ?: stringResource(R.string.diagnostics_default),
    )
    InfoRow(
        title = stringResource(R.string.diagnostics_tools),
        subtitle = stringResource(
            R.string.diagnostics_tools_value,
            snapshot.toolsEnabled,
            snapshot.toolsTotal,
        ),
    )

    SectionLabel(stringResource(R.string.diagnostics_mcp_section))
    McpCatalogRows(state)

    SectionLabel(stringResource(R.string.section_capabilities))
    snapshot.capabilities.forEach { line -> InfoRow(line.label, line.value) }

    SectionLabel(stringResource(R.string.section_reliability_status))
    snapshot.reliability.forEach { line -> InfoRow(line.label, line.value) }
    InfoRow(stringResource(R.string.diagnostics_self_test), snapshot.selfTest)

    SectionLabel(stringResource(R.string.section_events))
    if (snapshot.events.isEmpty()) {
        Paragraph(stringResource(R.string.diagnostics_events_empty))
    } else {
        val format = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
        snapshot.events.forEach { event ->
            InfoRow(format.format(Date(event.at)), event.message)
        }
    }
}

@Composable
private fun McpCatalogRows(state: DiagnosticsUiState.Ready) {
    val catalog = state.catalog
    when {
        state.catalogLoading && catalog == null ->
            Paragraph(stringResource(R.string.diagnostics_mcp_loading))

        state.catalogError != null -> Paragraph(
            stringResource(
                R.string.diagnostics_mcp_failed,
                state.catalogError.ifBlank { stringResource(R.string.diagnostics_no_answer) },
            ),
        )

        catalog == null || catalog.servers.isEmpty() ->
            Paragraph(stringResource(R.string.diagnostics_mcp_empty))

        else -> {
            InfoRow(
                title = stringResource(R.string.diagnostics_mcp_total_title),
                subtitle = pluralStringResource(
                    R.plurals.diagnostics_mcp_total,
                    catalog.totalTools,
                    catalog.totalTools,
                    catalog.servers.size,
                ),
            )
            catalog.servers.forEach { entry -> McpCatalogServerRow(entry) }
        }
    }
}

@Composable
private fun McpCatalogServerRow(entry: McpCatalogEntryRow) {
    val connection = when {
        !entry.connected -> stringResource(R.string.diagnostics_mcp_not_connected)
        entry.toolsKnown -> pluralStringResource(
            R.plurals.diagnostics_mcp_connected_tools,
            entry.toolCount,
            entry.toolCount,
        )

        else -> stringResource(R.string.diagnostics_mcp_unknown)
    }
    val subtitle = if (entry.builtIn) {
        connection + stringResource(R.string.diagnostics_dot_separator) +
            stringResource(R.string.diagnostics_mcp_built_in)
    } else {
        connection
    }
    InfoRow(title = entry.name, subtitle = subtitle)
    if (entry.toolNames.isNotEmpty()) {
        InfoRow(
            title = stringResource(R.string.diagnostics_mcp_names),
            subtitle = entry.toolNames.joinToString(", "),
        )
    }
}

@Composable
private fun healthSubtitle(state: DiagnosticsUiState.Ready): String {
    val probe = state.health
    return when {
        state.healthLoading -> stringResource(R.string.diagnostics_health_checking)

        probe != null -> stringResource(R.string.diagnostics_health_ok, probe.latencyMs) + "\n" +
            stringResource(
                R.string.diagnostics_health_flags,
                yesNo(probe.snapshot.opencode),
                yesNo(probe.snapshot.events),
                yesNo(probe.snapshot.tools),
            ) + "\n" + stringResource(
                R.string.diagnostics_health_extra,
                probe.snapshot.version.ifBlank {
                    stringResource(R.string.diagnostics_not_reported)
                },
                yesNo(probe.snapshot.phone),
                yesNo(probe.snapshot.workspace),
            )

        else -> stringResource(
            R.string.diagnostics_health_failed,
            state.healthError ?: stringResource(R.string.diagnostics_not_checked),
        )
    }
}

@Composable
private fun modelText(state: DiagnosticsUiState.Ready): String {
    val model = state.model
    return when {
        model != null -> model + stringResource(R.string.diagnostics_dot_separator) +
            state.provider.orEmpty()

        state.settingsLoading -> stringResource(R.string.diagnostics_health_checking)

        state.settingsError != null -> stringResource(
            R.string.diagnostics_unavailable,
            state.settingsError,
        )

        else -> stringResource(R.string.diagnostics_not_reported)
    }
}

@Composable
private fun yesNo(value: Boolean): String = stringResource(
    if (value) R.string.diagnostics_yes else R.string.diagnostics_no,
)

@Composable
private fun buildReport(state: DiagnosticsUiState.Ready): DiagnosticsReport {
    val notPaired = stringResource(R.string.diagnostics_not_paired)
    val checking = stringResource(R.string.diagnostics_health_checking)
    val snapshot = state.snapshot
    return DiagnosticsReport(
        generatedAt = System.currentTimeMillis(),
        serverName = snapshot.serverName ?: notPaired,
        backendUrl = snapshot.backendUrl.ifBlank { notPaired },
        device = snapshot.device ?: notPaired,
        health = state.health,
        healthError = state.healthError
            ?: if (state.healthLoading) checking else null,
        model = state.model ?: state.settingsError?.let {
            stringResource(R.string.diagnostics_unavailable, it)
        },
        provider = state.provider,
        steps = state.steps,
        capabilities = snapshot.capabilities,
        toolsEnabled = snapshot.toolsEnabled,
        toolsTotal = snapshot.toolsTotal,
        reliability = snapshot.reliability,
        selfTest = snapshot.selfTest,
        events = snapshot.events,
    )
}

private val PreviewDiagnosticsSnapshot = DiagnosticsSnapshot(
    serverName = "Jude home lab",
    backendUrl = "https://jude.example.ts.net",
    device = "Pixel 9",
    capabilities = listOf(
        DiagnosticLine("Voice input", "on-device"),
        DiagnosticLine("Attachments", "shared storage"),
    ),
    reliability = listOf(DiagnosticLine("Outbox worker", "running")),
    selfTest = "Passed 12 of 12 checks",
    events = listOf(DiagnosticEvent(at = 1_762_000_000_000L, message = "Backend answered in 84 ms")),
    toolsEnabled = 7,
    toolsTotal = 9,
)

private val PreviewDiagnosticsCatalog = McpCatalogRow(
    servers = listOf(
        McpCatalogEntryRow(
            name = "phone",
            connected = true,
            builtIn = true,
            toolCount = 12,
            toolNames = listOf("sms.send", "calendar.read"),
            toolsKnown = true,
        ),
    ),
    totalTools = 12,
)

private val PreviewDiagnosticsReady = DiagnosticsUiState.Ready(
    snapshot = PreviewDiagnosticsSnapshot,
    health = HealthProbe(
        snapshot = HealthSnapshot(
            ok = true,
            version = "0.9.2",
            opencode = true,
            events = true,
            tools = true,
            phone = true,
            workspace = true,
        ),
        latencyMs = 84L,
    ),
    model = "deepseek-v4",
    provider = "opencode-go",
    steps = 6,
    catalog = PreviewDiagnosticsCatalog,
)

@Preview(showBackground = true)
@Composable
internal fun DiagnosticsScreenPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    DiagnosticsScreen(
        state = PreviewDiagnosticsReady,
        onBack = {},
        onRetry = {},
        onCopyReport = {},
    )
}

@Preview(showBackground = true)
@Composable
internal fun DiagnosticsReadyPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    DiagnosticsReady(
        state = PreviewDiagnosticsReady,
        onRetry = {},
        onCopyReport = {},
    )
}

@Preview(showBackground = true)
@Composable
internal fun McpCatalogRowsPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    McpCatalogRows(state = PreviewDiagnosticsReady)
}

@Preview(showBackground = true)
@Composable
internal fun McpCatalogServerRowPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    McpCatalogServerRow(entry = PreviewDiagnosticsCatalog.servers.first())
}
