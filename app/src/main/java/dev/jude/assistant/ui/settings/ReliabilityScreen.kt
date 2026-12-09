package dev.jude.assistant.ui.settings

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import dev.jude.assistant.R
import dev.jude.assistant.diagnostics.ReliabilityGrants
import dev.jude.assistant.diagnostics.ReliabilityItem
import dev.jude.assistant.diagnostics.autostartGuide
import dev.jude.assistant.theme.JudeTheme as JudeThemeKind
import dev.jude.assistant.ui.components.ActionButton
import dev.jude.assistant.ui.components.ActionRow
import dev.jude.assistant.ui.components.ActionRowKind
import dev.jude.assistant.ui.components.InfoRow
import dev.jude.assistant.ui.components.JudeScreen
import dev.jude.assistant.ui.components.Paragraph
import dev.jude.assistant.ui.components.SectionLabel
import dev.jude.assistant.ui.theme.JudeTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Suppress("LongParameterList")
@Composable
internal fun ReliabilityScreen(
    state: ReliabilityUiState,
    onBack: () -> Unit,
    onBattery: () -> Unit,
    onAutostart: () -> Unit,
    onNotifications: () -> Unit,
    onExactAlarms: () -> Unit,
    onStartSelfTest: () -> Unit,
    onConsumeScheduled: () -> Unit,
    onConsumeFailure: () -> Unit,
    regressions: List<ReliabilityItem> = emptyList(),
    onDismissRegressions: () -> Unit = {},
) {
    val snapshot = state.snapshot
    val time = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
    val grants = ReliabilityGrants(
        batteryOptimizationIgnored = snapshot.batteryIgnored,
        notificationsEnabled = snapshot.notificationsEnabled,
        exactAlarmsAllowed = snapshot.exactAlarmsAllowed,
    )

    JudeScreen(title = stringResource(R.string.background_reliability_title), onBack = onBack) {
        SectionLabel(stringResource(R.string.reliability_checklist))
        Paragraph(
            stringResource(R.string.settings_background_reliability_ready, snapshot.readyCount) +
                " " + stringResource(R.string.reliability_first_run_note),
        )
        if (regressions.isNotEmpty()) {
            SectionLabel(stringResource(R.string.reliability_reset_section))
            Paragraph(stringResource(R.string.reliability_reset_summary))
            ActionButton(
                label = stringResource(R.string.reliability_reset_dismiss_title),
                onClick = onDismissRegressions,
            )
        }
        ReliabilityChecklistRows(
            grants = grants,
            manufacturer = snapshot.manufacturer,
            onBattery = onBattery,
            onAutostart = onAutostart,
            onNotifications = onNotifications,
            onExactAlarms = onExactAlarms,
        )

        SectionLabel(stringResource(R.string.reliability_self_test_section))
        Paragraph(stringResource(R.string.reliability_self_test_summary))
        InfoRow(
            title = stringResource(R.string.reliability_self_test_title),
            subtitle = selfTestStatus(snapshot.selfTest, time),
        )
        ActionButton(
            label = stringResource(R.string.reliability_self_test_start),
            onClick = onStartSelfTest,
        )
    }

    if (state.selfTestScheduled) {
        AlertDialog(
            onDismissRequest = onConsumeScheduled,
            title = { Text(stringResource(R.string.reliability_self_test_scheduled_title)) },
            text = { Text(stringResource(R.string.reliability_self_test_scheduled_message)) },
            confirmButton = {
                TextButton(onClick = onConsumeScheduled) {
                    Text(stringResource(R.string.close))
                }
            },
        )
    }
    if (state.selfTestScheduleFailed) {
        AlertDialog(
            onDismissRequest = onConsumeFailure,
            title = { Text(stringResource(R.string.reliability_self_test_scheduled_title)) },
            text = { Text(stringResource(R.string.reliability_self_test_schedule_failed)) },
            confirmButton = {
                TextButton(onClick = onConsumeFailure) {
                    Text(stringResource(R.string.close))
                }
            },
        )
    }
}

/**
 * The four rows, shared by the Settings screen and the first-run/reset prompt. Each row only says
 * "ready" when [ReliabilityGrants] reports a grant the platform API actually returned; autostart
 * stays a manual row with the vendor steps.
 */
@Composable
internal fun ReliabilityChecklistRows(
    grants: ReliabilityGrants,
    manufacturer: String,
    onBattery: () -> Unit,
    onAutostart: () -> Unit,
    onNotifications: () -> Unit,
    onExactAlarms: () -> Unit,
) {
    val guide = remember(manufacturer) { autostartGuide(manufacturer) }
    if (grants.batteryOptimizationIgnored) {
        InfoRow(
            title = stringResource(R.string.reliability_battery_title),
            subtitle = stringResource(R.string.reliability_battery_ready),
        )
    } else {
        ActionRow(
            title = stringResource(R.string.reliability_battery_title),
            subtitle = stringResource(R.string.reliability_battery_missing),
            onClick = onBattery,
            kind = ActionRowKind.Navigation,
        )
    }
    ActionRow(
        title = stringResource(R.string.reliability_autostart_title),
        subtitle = stringResource(R.string.reliability_autostart_manual, guide.label),
        onClick = onAutostart,
        kind = ActionRowKind.Navigation,
    )
    if (grants.notificationsEnabled) {
        InfoRow(
            title = stringResource(R.string.reliability_notifications_title),
            subtitle = stringResource(R.string.reliability_notifications_ready),
        )
    } else {
        ActionRow(
            title = stringResource(R.string.reliability_notifications_title),
            subtitle = stringResource(R.string.reliability_notifications_missing),
            onClick = onNotifications,
            kind = ActionRowKind.Navigation,
        )
    }
    if (grants.exactAlarmsAllowed) {
        InfoRow(
            title = stringResource(R.string.reliability_exact_alarms_title),
            subtitle = stringResource(R.string.reliability_exact_alarms_ready),
        )
    } else {
        ActionRow(
            title = stringResource(R.string.reliability_exact_alarms_title),
            subtitle = stringResource(R.string.reliability_exact_alarms_missing),
            onClick = onExactAlarms,
            kind = ActionRowKind.Navigation,
        )
    }
}

@Composable
private fun selfTestStatus(state: SelfTestInfo, time: SimpleDateFormat): String = when (state.status) {
    ReliabilitySelfTest.NONE -> stringResource(R.string.reliability_self_test_none)
    ReliabilitySelfTest.WAITING -> stringResource(R.string.reliability_self_test_waiting)
    ReliabilitySelfTest.DELIVERED -> stringResource(
        R.string.reliability_self_test_delivered,
        time.format(Date(state.deliveredAt ?: 0L)),
    )
    ReliabilitySelfTest.MISSED -> stringResource(
        R.string.reliability_self_test_missed,
        time.format(Date(state.scheduledAt ?: 0L)),
    )
}

@Preview(showBackground = true)
@Composable
internal fun ReliabilityScreenPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    ReliabilityScreen(
        state = ReliabilityUiState(
            snapshot = ReliabilitySnapshot(
                batteryIgnored = true,
                notificationsEnabled = true,
                exactAlarmsAllowed = false,
                manufacturer = "Xiaomi",
                readyCount = 2,
                selfTest = SelfTestInfo(
                    status = ReliabilitySelfTest.DELIVERED,
                    scheduledAt = System.currentTimeMillis() - 120_000L,
                    deliveredAt = System.currentTimeMillis() - 60_000L,
                ),
            ),
        ),
        onBack = {},
        onBattery = {},
        onAutostart = {},
        onNotifications = {},
        onExactAlarms = {},
        onStartSelfTest = {},
        onConsumeScheduled = {},
        onConsumeFailure = {},
        regressions = listOf(ReliabilityItem.NOTIFICATIONS),
        onDismissRegressions = {},
    )
}

@Preview(showBackground = true)
@Composable
internal fun ReliabilityChecklistRowsPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    ReliabilityChecklistRows(
        grants = ReliabilityGrants(
            batteryOptimizationIgnored = true,
            notificationsEnabled = false,
            exactAlarmsAllowed = true,
        ),
        manufacturer = "Xiaomi",
        onBattery = {},
        onAutostart = {},
        onNotifications = {},
        onExactAlarms = {},
    )
}
