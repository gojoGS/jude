package dev.jude.assistant.ui.settings

import android.content.Intent
import android.content.pm.PackageManager
import android.widget.Toast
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.jude.assistant.R
import dev.jude.assistant.capture.ScreenTextRules
import dev.jude.assistant.capture.ScreenTileHandoff
import dev.jude.assistant.platform.CapabilityState
import dev.jude.assistant.ui.theme.LocalJudeTheme
import java.util.Locale

@Composable
internal fun ScreenAwarenessRoute(
    onBack: () -> Unit,
    viewModel: ScreenAwarenessViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val noSettingsScreen = stringResource(R.string.toast_no_settings_screen)
    val blockedCapped = pluralStringResource(
        R.plurals.screen_awareness_blocked_capped,
        ScreenTextRules.MAX_BLOCKED_APPS,
        ScreenTextRules.MAX_BLOCKED_APPS,
    )
    val openAccessSettings: () -> Unit = {
        runCatching {
            context.startActivity(CapabilityState.accessibilitySettingsIntent())
        }.onFailure {
            Toast.makeText(
                context,
                noSettingsScreen,
                Toast.LENGTH_SHORT,
            ).show()
        }
    }
    var showBlockedApps by remember { mutableStateOf(false) }
    var tileNotice by remember { mutableStateOf<ScreenTileHandoff.Notice?>(null) }
    LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
        viewModel.refresh()
        // A tile tap that could not capture lands here with its reason; consume it on resume so
        // a tap while this screen is already open also shows the notice.
        tileNotice = ScreenTileHandoff.consumeNotice() ?: tileNotice
    }
    ScreenAwarenessScreen(
        state = state,
        onBack = onBack,
        onOpenAccessSettings = openAccessSettings,
        onToggleEnabled = viewModel::setEnabled,
        onToggleAsk = viewModel::setAskEveryTime,
        onBlockedApps = { showBlockedApps = true },
        onDismissPermissionPrompt = viewModel::dismissPermissionPrompt,
    )
    if (showBlockedApps) {
        ScreenAwarenessBlockedAppsDialog(
            current = viewModel.blockedPackages(),
            onDismiss = { showBlockedApps = false },
            onSave = { packages ->
                showBlockedApps = false
                if (packages.size > ScreenTextRules.MAX_BLOCKED_APPS) {
                    Toast.makeText(
                        context,
                        blockedCapped,
                        Toast.LENGTH_LONG,
                    ).show()
                }
                viewModel.setBlockedPackages(packages)
            },
        )
    }
    tileNotice?.let { notice ->
        AlertDialog(
            onDismissRequest = { tileNotice = null },
            title = {
                Text(
                    stringResource(
                        if (notice == ScreenTileHandoff.Notice.DISABLED) {
                            R.string.screen_tile_off_title
                        } else {
                            R.string.screen_awareness_permission_title
                        },
                    ),
                )
            },
            text = {
                Text(
                    stringResource(
                        if (notice == ScreenTileHandoff.Notice.DISABLED) {
                            R.string.screen_tile_off_message
                        } else {
                            R.string.screen_tile_no_access_message
                        },
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        tileNotice = null
                        if (notice == ScreenTileHandoff.Notice.NO_ACCESS) openAccessSettings()
                    },
                ) {
                    Text(
                        stringResource(
                            if (notice == ScreenTileHandoff.Notice.NO_ACCESS) {
                                R.string.screen_awareness_permission_open
                            } else {
                                R.string.close
                            },
                        ),
                    )
                }
            },
        )
    }
}

private data class ScreenAwarenessApp(val label: String, val packageName: String)

@Composable
private fun ScreenAwarenessBlockedAppsDialog(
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
                    ScreenAwarenessApp(
                        label = info.loadLabel(context.packageManager).toString(),
                        packageName = activityInfo.packageName,
                    )
                }
                .distinctBy { it.packageName }
                .sortedBy { it.label.lowercase(Locale.getDefault()) }
        }.getOrDefault(emptyList())
    }
    var selected by remember { mutableStateOf(current) }
    val theme = LocalJudeTheme.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.screen_awareness_blocked_title)) },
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
