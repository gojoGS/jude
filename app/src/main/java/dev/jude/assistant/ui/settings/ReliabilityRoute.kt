package dev.jude.assistant.ui.settings

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.annotation.StringRes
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
import androidx.compose.ui.tooling.preview.Preview
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.jude.assistant.R
import dev.jude.assistant.diagnostics.AutostartGuide
import dev.jude.assistant.diagnostics.EventLog
import dev.jude.assistant.diagnostics.ReliabilityGrants
import dev.jude.assistant.diagnostics.ReliabilityItem
import dev.jude.assistant.diagnostics.ReliabilityPrompt
import dev.jude.assistant.diagnostics.ReliabilityWatchStore
import dev.jude.assistant.diagnostics.autostartGuide
import dev.jude.assistant.diagnostics.currentReliabilityGrants
import dev.jude.assistant.diagnostics.openReliabilityRegressions
import dev.jude.assistant.diagnostics.reliabilityPrompt
import dev.jude.assistant.platform.CapabilityState
import dev.jude.assistant.theme.JudeTheme as JudeThemeKind
import dev.jude.assistant.ui.components.JudeDialog
import dev.jude.assistant.ui.theme.JudeTheme

@Composable
internal fun ReliabilityRoute(
    onBack: () -> Unit,
    viewModel: ReliabilityViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val store = remember(context) { ReliabilityWatchStore(context) }
    val launcher = rememberReliabilityLauncher()
    var regressions by remember { mutableStateOf(emptyList<ReliabilityItem>()) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refresh()
        val current = currentReliabilityGrants(context)
        regressions = openReliabilityRegressions(store.observe(current), current)
    }

    ReliabilityScreen(
        state = state,
        onBack = onBack,
        onBattery = launcher::battery,
        onAutostart = { launcher.autostart(state.snapshot.manufacturer) },
        onNotifications = launcher::notifications,
        onExactAlarms = launcher::exactAlarms,
        onStartSelfTest = viewModel::startSelfTest,
        onConsumeScheduled = viewModel::consumeSelfTestScheduled,
        onConsumeFailure = viewModel::consumeSelfTestScheduleFailed,
        regressions = regressions,
        onDismissRegressions = {
            store.acknowledge(currentReliabilityGrants(context))
            regressions = emptyList()
        },
    )

    launcher.autostartSteps?.let { guide ->
        AutostartStepsDialog(
            guide = guide,
            onOpenSettings = launcher::openAppSettings,
            onDismiss = launcher::dismissSteps,
        )
    }
}

/**
 * The first-run checklist and the post-reboot "a grant was reset" note, over whatever screen the
 * user landed on. A dialog is a window, so it takes no layout from the host; dismiss acknowledges
 * the prompt and nothing else, so pairing and normal use never wait on it.
 */
@Composable
internal fun ReliabilityAttentionHost() {
    val context = LocalContext.current
    val store = remember(context) { ReliabilityWatchStore(context) }
    val launcher = rememberReliabilityLauncher()
    var attention by remember { mutableStateOf(evaluateAttention(store, context)) }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        attention = evaluateAttention(store, context)
    }

    val shown = attention
    if (shown != null) {
        val acknowledge = {
            store.acknowledge(currentReliabilityGrants(context))
            attention = null
        }
        JudeDialog(
            title = stringResource(promptTitle(shown.prompt)),
            text = stringResource(promptBody(shown.prompt)),
            confirmLabel = stringResource(R.string.reliability_prompt_dismiss),
            onConfirm = acknowledge,
            onDismiss = acknowledge,
        ) {
            ReliabilityChecklistRows(
                grants = shown.grants,
                manufacturer = Build.MANUFACTURER.orEmpty(),
                onBattery = launcher::battery,
                onAutostart = { launcher.autostart(Build.MANUFACTURER.orEmpty()) },
                onNotifications = launcher::notifications,
                onExactAlarms = launcher::exactAlarms,
            )
        }
    }

    launcher.autostartSteps?.let { guide ->
        AutostartStepsDialog(
            guide = guide,
            onOpenSettings = launcher::openAppSettings,
            onDismiss = launcher::dismissSteps,
        )
    }
}

/** The prompt's live row facts, captured with the prompt so a re-grant refreshes both together. */
private data class ReliabilityAttention(
    val prompt: ReliabilityPrompt,
    val grants: ReliabilityGrants,
)

private fun evaluateAttention(
    store: ReliabilityWatchStore,
    context: Context,
): ReliabilityAttention? {
    val grants = currentReliabilityGrants(context)
    val prompt = reliabilityPrompt(store.observe(grants), grants) ?: return null
    return ReliabilityAttention(prompt = prompt, grants = grants)
}

@StringRes
private fun promptTitle(prompt: ReliabilityPrompt): Int = when (prompt) {
    ReliabilityPrompt.FirstRun -> R.string.reliability_prompt_first_run_title
    is ReliabilityPrompt.Regressed -> R.string.reliability_prompt_regressed_title
}

@StringRes
private fun promptBody(prompt: ReliabilityPrompt): Int = when (prompt) {
    ReliabilityPrompt.FirstRun -> R.string.reliability_prompt_first_run_body
    is ReliabilityPrompt.Regressed -> R.string.reliability_prompt_regressed_body
}

@Composable
private fun AutostartStepsDialog(
    guide: AutostartGuide,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.reliability_autostart_steps_title)) },
        text = { Text(guide.steps.joinToString("\n\n")) },
        confirmButton = {
            TextButton(onClick = onOpenSettings) {
                Text(stringResource(R.string.reliability_autostart_open))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.close))
            }
        },
    )
}

@Composable
private fun rememberReliabilityLauncher(): ReliabilityLauncher {
    val context = LocalContext.current
    val noSettingsScreen = stringResource(R.string.toast_no_settings_screen)
    return remember(context, noSettingsScreen) { ReliabilityLauncher(context, noSettingsScreen) }
}

/**
 * The system-settings hops the checklist and its prompts share. Autostart falls back to the steps
 * dialog when the OEM hides the screen, so the caller renders [autostartSteps] as a dialog.
 */
internal class ReliabilityLauncher(
    private val context: Context,
    private val noSettingsScreen: String,
) {
    var autostartSteps by mutableStateOf<AutostartGuide?>(null)
        private set

    fun battery() {
        val opened = tryStart(
            CapabilityState.batteryOptimizationRequestIntent(context),
            "Battery exemption request unavailable",
        )
        if (!opened) openSettings(CapabilityState.batteryOptimizationSettingsIntent())
    }

    fun autostart(manufacturer: String) {
        val guide = autostartGuide(manufacturer)
        val component = guide.component?.let { ComponentName.unflattenFromString(it) }
        if (component == null || !tryStart(Intent().setComponent(component), "Autostart screen unavailable")) {
            autostartSteps = guide
        }
    }

    fun notifications() {
        openSettings(CapabilityState.notificationSettingsIntent(context))
    }

    fun exactAlarms() {
        openSettings(CapabilityState.exactAlarmSettingsIntent(context))
    }

    fun dismissSteps() {
        autostartSteps = null
    }

    fun openAppSettings() {
        autostartSteps = null
        openSettings(CapabilityState.appSettingsIntent(context))
    }

    private fun openSettings(intent: Intent) {
        if (!tryStart(intent, "Settings screen unavailable")) {
            Toast.makeText(context, noSettingsScreen, Toast.LENGTH_SHORT).show()
        }
    }

    private fun tryStart(intent: Intent, failure: String): Boolean =
        runCatching { context.startActivity(intent) }
            .onFailure { error -> EventLog.add("$failure: ${error.javaClass.simpleName}") }
            .isSuccess
}

@Preview(showBackground = true)
@Composable
internal fun AutostartStepsDialogPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    AutostartStepsDialog(
        guide = autostartGuide("Xiaomi"),
        onOpenSettings = {},
        onDismiss = {},
    )
}
