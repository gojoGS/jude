package dev.jude.assistant.ui.settings

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.jude.assistant.R
import dev.jude.assistant.actions.ActionSettings
import dev.jude.assistant.backend.BackendConfig
import dev.jude.assistant.devices.DeviceBridgeService
import dev.jude.assistant.diagnostics.EventLog
import dev.jude.assistant.platform.AppVisibility
import dev.jude.assistant.platform.CapabilityState
import dev.jude.assistant.platform.JudeNotificationListener
import dev.jude.assistant.platform.ShizukuAccess
import dev.jude.assistant.theme.JudeTheme as JudeThemeKind
import dev.jude.assistant.ui.theme.JudeTheme
import dev.jude.assistant.ui.theme.LocalJudeTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

@Suppress(
    "LongMethod",
    "CyclomaticComplexMethod",
    "TooGenericExceptionCaught",
)
@Composable
internal fun PermissionsRoute(
    onBack: () -> Unit,
    viewModel: PermissionsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    var calendarRequest by remember { mutableStateOf(false) }
    var calendarWriteRequest by remember { mutableStateOf(false) }
    var calendarHelp by remember { mutableStateOf(false) }
    var calendarWriteHelp by remember { mutableStateOf(false) }
    var locationAsked by remember { mutableStateOf(false) }
    var smsHelp by remember { mutableStateOf<String?>(null) }
    var showBlockedApps by remember { mutableStateOf(false) }

    fun toast(message: String) {
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }

    fun toast(resource: Int) {
        Toast.makeText(context, resources.getString(resource), Toast.LENGTH_SHORT).show()
    }

    fun openSettings(intent: Intent) {
        try {
            context.startActivity(intent)
        } catch (error: Exception) {
            EventLog.add("Settings screen unavailable: ${error.javaClass.simpleName}")
            toast(R.string.toast_no_settings_screen)
        }
    }

    fun startBridgeIfPossible() {
        if (!BackendConfig(context).isConfigured) return
        // Tapping a switch or the stopped bridge row is the user asking for the bridge again; it
        // clears the stop the notification recorded, or the policy would refuse this start.
        viewModel.setBridgeStopped(false)
        DeviceBridgeService.start(context)
    }

    val permissions = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        val deniedCalendar = calendarRequest
        val deniedCalendarWrite = calendarWriteRequest
        calendarRequest = false
        calendarWriteRequest = false
        viewModel.refresh()
        if (deniedCalendar && !CapabilityState.calendarGranted(context)) calendarHelp = true
        if (deniedCalendarWrite && !CapabilityState.calendarWriteGranted(context)) {
            calendarWriteHelp = true
        }
    }

    fun grantSms() {
        toast(R.string.toast_sms_granting)
        scope.launch(Dispatchers.IO) {
            val error = ShizukuAccess.grantReadSms(context.packageName)
            withContext(Dispatchers.Main.immediate) {
                if (CapabilityState.smsGranted(context)) {
                    toast(R.string.toast_sms_granted)
                    viewModel.refresh()
                } else {
                    smsHelp = resources.getString(
                        R.string.sms_grant_failed,
                        error ?: resources.getString(R.string.sms_permission_not_granted),
                    )
                }
            }
        }
    }

    DisposableEffect(Unit) {
        val listener = Shizuku.OnRequestPermissionResultListener { requestCode, result ->
            if (requestCode == ShizukuAccess.REQUEST_CODE) {
                if (result == PackageManager.PERMISSION_GRANTED) {
                    grantSms()
                } else {
                    toast(R.string.toast_shizuku_denied)
                }
            }
        }
        Shizuku.addRequestPermissionResultListener(listener)
        onDispose { Shizuku.removeRequestPermissionResultListener(listener) }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refresh()
        if (CapabilityState.notificationAccess(context) && !JudeNotificationListener.connected()) {
            JudeNotificationListener.rebind(context)
        }
    }

    PermissionsScreen(
        state = state,
        onBack = onBack,
        onToggleActions = { enabled ->
            viewModel.setActionsEnabled(enabled)
            if (enabled) {
                startBridgeIfPossible()
            } else {
                DeviceBridgeService.stop(context)
            }
        },
        onToggleBackground = { enabled ->
            viewModel.setBackgroundEnabled(enabled)
            if (enabled) {
                // The switch is the user's consent; the write above is asynchronous, so the start
                // reads the actions switch instead of waiting for the background one to commit.
                if (ActionSettings.actionsEnabled(context)) startBridgeIfPossible()
            } else if (!AppVisibility.visible) {
                DeviceBridgeService.stop(context)
            }
        },
        onToggleTool = viewModel::setToolEnabled,
        onStartBridge = ::startBridgeIfPossible,
        onRequestNotifications = {
            openSettings(CapabilityState.notificationAccessIntent())
        },
        onRequestDnd = {
            openSettings(CapabilityState.dndAccessIntent())
        },
        onRequestFullScreen = {
            openSettings(CapabilityState.fullScreenIntentAccessIntent(context))
        },
        onRequestContacts = {
            val missing = buildList {
                if (!CapabilityState.contactsGranted(context)) add(Manifest.permission.READ_CONTACTS)
                if (!CapabilityState.callGranted(context)) add(Manifest.permission.CALL_PHONE)
            }
            if (missing.isEmpty()) {
                toast(R.string.toast_contacts_already_granted)
            } else {
                permissions.launch(missing.toTypedArray())
            }
        },
        onRequestLocation = {
            if (CapabilityState.fineLocationGranted(context) &&
                CapabilityState.coarseLocationGranted(context)
            ) {
                openSettings(CapabilityState.appSettingsIntent(context))
            } else {
                val activity = context as? Activity
                val canAsk = activity != null && (
                    ActivityCompat.shouldShowRequestPermissionRationale(
                        activity,
                        Manifest.permission.ACCESS_FINE_LOCATION,
                    ) || ActivityCompat.shouldShowRequestPermissionRationale(
                        activity,
                        Manifest.permission.ACCESS_COARSE_LOCATION,
                    )
                    )
                if (!locationAsked || canAsk) {
                    locationAsked = true
                    permissions.launch(
                        arrayOf(
                            Manifest.permission.ACCESS_COARSE_LOCATION,
                            Manifest.permission.ACCESS_FINE_LOCATION,
                        ),
                    )
                } else {
                    openSettings(CapabilityState.appSettingsIntent(context))
                }
            }
        },
        onRequestCalendarRead = {
            if (CapabilityState.calendarGranted(context)) {
                toast(R.string.access_calendar_already_granted)
            } else {
                calendarRequest = true
                permissions.launch(arrayOf(Manifest.permission.READ_CALENDAR))
            }
        },
        onRequestCalendarWrite = {
            if (CapabilityState.calendarWriteGranted(context)) {
                toast(R.string.access_calendar_write_already_granted)
            } else {
                val missing = buildList {
                    if (!CapabilityState.calendarGranted(context)) add(Manifest.permission.READ_CALENDAR)
                    add(Manifest.permission.WRITE_CALENDAR)
                }
                calendarWriteRequest = true
                permissions.launch(missing.toTypedArray())
            }
        },
        onRequestSms = {
            if (CapabilityState.smsGranted(context)) {
                toast(R.string.toast_sms_already_granted)
            } else {
                when {
                    !ShizukuAccess.installed(context) ->
                        smsHelp = resources.getString(R.string.sms_shizuku_missing)
                    !ShizukuAccess.running() ->
                        smsHelp = resources.getString(R.string.sms_shizuku_not_running)
                    !ShizukuAccess.authorized() -> ShizukuAccess.requestPermission()
                    else -> grantSms()
                }
            }
        },
        onBlockedApps = { showBlockedApps = true },
    )

    if (calendarHelp) {
        AlertDialog(
            onDismissRequest = { calendarHelp = false },
            title = { Text(stringResource(R.string.access_calendar_help_title)) },
            text = { Text(stringResource(R.string.access_calendar_help_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        calendarHelp = false
                        openSettings(CapabilityState.appSettingsIntent(context))
                    },
                ) {
                    Text(stringResource(R.string.access_calendar_app_settings))
                }
            },
            dismissButton = {
                TextButton(onClick = { calendarHelp = false }) {
                    Text(stringResource(R.string.close))
                }
            },
        )
    }
    if (calendarWriteHelp) {
        AlertDialog(
            onDismissRequest = { calendarWriteHelp = false },
            title = { Text(stringResource(R.string.access_calendar_write_help_title)) },
            text = { Text(stringResource(R.string.access_calendar_write_help_message)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        calendarWriteHelp = false
                        openSettings(CapabilityState.appSettingsIntent(context))
                    },
                ) {
                    Text(stringResource(R.string.access_calendar_app_settings))
                }
            },
            dismissButton = {
                TextButton(onClick = { calendarWriteHelp = false }) {
                    Text(stringResource(R.string.close))
                }
            },
        )
    }
    smsHelp?.let { reason ->
        SmsHelpDialog(reason = reason, onDismiss = { smsHelp = null })
    }
    if (showBlockedApps) {
        BlockedAppsDialog(
            current = viewModel.blockedPackages(),
            onDismiss = { showBlockedApps = false },
            onSave = { packages ->
                showBlockedApps = false
                viewModel.setBlockedPackages(packages)
            },
        )
    }
}

@Composable
private fun SmsHelpDialog(reason: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val adb = ShizukuAccess.adbCommand(context.packageName)
    val smsTitle = stringResource(R.string.access_sms_title)
    val commandCopied = stringResource(R.string.toast_command_copied)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(smsTitle) },
        text = {
            Text(stringResource(R.string.sms_setup_message, reason, adb))
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val clipboard = context.getSystemService(ClipboardManager::class.java)
                    clipboard?.setPrimaryClip(
                        ClipData.newPlainText(
                            smsTitle,
                            adb,
                        ),
                    )
                    Toast.makeText(
                        context,
                        commandCopied,
                        Toast.LENGTH_SHORT,
                    ).show()
                    onDismiss()
                },
            ) {
                Text(stringResource(R.string.sms_copy_command))
            }
        },
        dismissButton = {
            Row {
                if (ShizukuAccess.installed(context) && !ShizukuAccess.running()) {
                    TextButton(
                        onClick = {
                            context.packageManager
                                .getLaunchIntentForPackage("moe.shizuku.privileged.api")
                                ?.let { intent -> context.startActivity(intent) }
                        },
                    ) {
                        Text(stringResource(R.string.sms_open_shizuku))
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.close))
                }
            }
        },
    )
}

private data class LaunchableApp(val label: String, val packageName: String)

@Composable
private fun BlockedAppsDialog(
    current: Set<String>,
    onDismiss: () -> Unit,
    onSave: (Set<String>) -> Unit,
) {
    val context = LocalContext.current
    val apps = remember {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        runCatching {
            context.packageManager.queryIntentActivities(intent, PackageManager.MATCH_ALL)
                .mapNotNull { info ->
                    val activityInfo = info.activityInfo ?: return@mapNotNull null
                    LaunchableApp(
                        label = info.loadLabel(context.packageManager).toString(),
                        packageName = activityInfo.packageName,
                    )
                }
                .distinctBy { it.packageName }
                .sortedBy { it.label.lowercase() }
        }.getOrDefault(emptyList())
    }
    var selected by remember { mutableStateOf(current) }
    val theme = LocalJudeTheme.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.apps_blocked_title)) },
        text = {
            if (apps.isEmpty()) {
                Text(stringResource(R.string.toast_no_launchable_apps))
            } else {
                Column(
                    modifier = Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    apps.forEach { app ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    selected = if (selected.contains(app.packageName)) {
                                        selected - app.packageName
                                    } else {
                                        selected + app.packageName
                                    }
                                }
                                .padding(vertical = dimensionResource(R.dimen.space_4)),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = selected.contains(app.packageName),
                                onCheckedChange = null,
                            )
                            Text(
                                text = stringResource(
                                    R.string.access_blocked_app_label,
                                    app.label,
                                    app.packageName,
                                ),
                                style = theme.type.bodySmall,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(
                        apps.filter { selected.contains(it.packageName) }
                            .map { it.packageName }
                            .toSet(),
                    )
                },
                enabled = apps.isNotEmpty(),
            ) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.confirmation_cancel))
            }
        },
    )
}

@Preview(showBackground = true)
@Composable
internal fun SmsHelpDialogPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    SmsHelpDialog(reason = "Shizuku is not running.", onDismiss = {})
}

@Preview(showBackground = true)
@Composable
internal fun BlockedAppsDialogPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    BlockedAppsDialog(
        current = setOf("com.example.chat"),
        onDismiss = {},
        onSave = {},
    )
}
