package dev.jude.assistant.ui.settings

import android.content.ComponentName
import android.content.Intent
import android.widget.Toast
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.jude.assistant.R
import dev.jude.assistant.diagnostics.AutostartGuide
import dev.jude.assistant.diagnostics.EventLog
import dev.jude.assistant.diagnostics.autostartGuide
import dev.jude.assistant.platform.CapabilityState

@Suppress("TooGenericExceptionCaught")
@Composable
internal fun ReliabilityRoute(
    onBack: () -> Unit,
    viewModel: ReliabilityViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val noSettingsScreen = stringResource(R.string.toast_no_settings_screen)
    var autostartSteps by remember { mutableStateOf<AutostartGuide?>(null) }

    fun openSettings(intent: Intent) {
        try {
            context.startActivity(intent)
        } catch (error: Exception) {
            EventLog.add("Settings screen unavailable: ${error.javaClass.simpleName}")
            Toast.makeText(
                context,
                noSettingsScreen,
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refresh()
    }

    ReliabilityScreen(
        state = state,
        onBack = onBack,
        onBattery = {
            try {
                context.startActivity(CapabilityState.batteryOptimizationRequestIntent(context))
            } catch (error: Exception) {
                EventLog.add("Battery exemption request unavailable: ${error.javaClass.simpleName}")
                openSettings(CapabilityState.batteryOptimizationSettingsIntent())
            }
        },
        onAutostart = {
            val guide = autostartGuide(state.snapshot.manufacturer)
            val component = guide.component
            val name = component?.let { ComponentName.unflattenFromString(it) }
            if (name == null) {
                autostartSteps = guide
            } else {
                try {
                    context.startActivity(Intent().setComponent(name))
                } catch (error: Exception) {
                    EventLog.add("Autostart screen unavailable: ${error.javaClass.simpleName}")
                    autostartSteps = guide
                }
            }
        },
        onNotifications = {
            openSettings(CapabilityState.notificationSettingsIntent(context))
        },
        onExactAlarms = {
            openSettings(CapabilityState.exactAlarmSettingsIntent(context))
        },
        onStartSelfTest = viewModel::startSelfTest,
        onConsumeScheduled = viewModel::consumeSelfTestScheduled,
        onConsumeFailure = viewModel::consumeSelfTestScheduleFailed,
    )

    autostartSteps?.let { guide ->
        AlertDialog(
            onDismissRequest = { autostartSteps = null },
            title = { Text(stringResource(R.string.reliability_autostart_steps_title)) },
            text = { Text(guide.steps.joinToString("\n\n")) },
            confirmButton = {
                TextButton(
                    onClick = {
                        autostartSteps = null
                        openSettings(CapabilityState.appSettingsIntent(context))
                    },
                ) {
                    Text(stringResource(R.string.reliability_autostart_open))
                }
            },
            dismissButton = {
                TextButton(onClick = { autostartSteps = null }) {
                    Text(stringResource(R.string.close))
                }
            },
        )
    }
}
