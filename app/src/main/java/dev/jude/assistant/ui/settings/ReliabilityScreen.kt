package dev.jude.assistant.ui.settings

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import dev.jude.assistant.R
import dev.jude.assistant.diagnostics.autostartGuide
import dev.jude.assistant.ui.components.ActionRow
import dev.jude.assistant.ui.components.InfoRow
import dev.jude.assistant.ui.components.JudeScreen
import dev.jude.assistant.ui.components.Paragraph
import dev.jude.assistant.ui.components.SectionLabel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Suppress("LongParameterList")
@Composable
fun ReliabilityScreen(
    state: ReliabilityUiState,
    onBack: () -> Unit,
    onBattery: () -> Unit,
    onAutostart: () -> Unit,
    onNotifications: () -> Unit,
    onExactAlarms: () -> Unit,
    onStartSelfTest: () -> Unit,
    onConsumeScheduled: () -> Unit,
    onConsumeFailure: () -> Unit,
) {
    val snapshot = state.snapshot
    val time = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }
    val guide = remember(snapshot.manufacturer) { autostartGuide(snapshot.manufacturer) }

    JudeScreen(title = stringResource(R.string.background_reliability_title), onBack = onBack) {
        SectionLabel(stringResource(R.string.reliability_checklist))
        Paragraph(
            stringResource(R.string.settings_background_reliability_ready, snapshot.readyCount) +
                " " + stringResource(R.string.reliability_first_run_note),
        )
        if (snapshot.batteryIgnored) {
            InfoRow(
                title = stringResource(R.string.reliability_battery_title),
                subtitle = stringResource(R.string.reliability_battery_ready),
            )
        } else {
            ActionRow(
                title = stringResource(R.string.reliability_battery_title),
                subtitle = stringResource(R.string.reliability_battery_missing),
                onClick = onBattery,
            )
        }
        ActionRow(
            title = stringResource(R.string.reliability_autostart_title),
            subtitle = stringResource(R.string.reliability_autostart_manual, guide.label),
            onClick = onAutostart,
        )
        if (snapshot.notificationsEnabled) {
            InfoRow(
                title = stringResource(R.string.reliability_notifications_title),
                subtitle = stringResource(R.string.reliability_notifications_ready),
            )
        } else {
            ActionRow(
                title = stringResource(R.string.reliability_notifications_title),
                subtitle = stringResource(R.string.reliability_notifications_missing),
                onClick = onNotifications,
            )
        }
        if (snapshot.exactAlarmsAllowed) {
            InfoRow(
                title = stringResource(R.string.reliability_exact_alarms_title),
                subtitle = stringResource(R.string.reliability_exact_alarms_ready),
            )
        } else {
            ActionRow(
                title = stringResource(R.string.reliability_exact_alarms_title),
                subtitle = stringResource(R.string.reliability_exact_alarms_missing),
                onClick = onExactAlarms,
            )
        }

        SectionLabel(stringResource(R.string.reliability_self_test_section))
        Paragraph(stringResource(R.string.reliability_self_test_summary))
        InfoRow(
            title = stringResource(R.string.reliability_self_test_title),
            subtitle = selfTestStatus(snapshot.selfTest, time),
        )
        ActionRow(
            title = stringResource(R.string.reliability_self_test_start),
            subtitle = stringResource(R.string.reliability_self_test_start_subtitle),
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
