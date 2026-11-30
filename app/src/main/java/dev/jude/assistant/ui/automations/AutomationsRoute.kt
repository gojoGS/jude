package dev.jude.assistant.ui.automations

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** The thin host: permission launchers, the resume re-arm, and the screen's callbacks. */
@Composable
internal fun AutomationsRoute(
    onBack: () -> Unit,
    viewModel: AutomationsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { viewModel.onResume() }
    val locationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { viewModel.onResume() }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.onResume()
    }
    LaunchedEffect(state.requestNotificationPermission) {
        if (state.requestNotificationPermission) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            viewModel.notificationPermissionShown()
        }
    }

    AutomationsScreen(
        state = state,
        actions = AutomationsActions(
            onBack = {
                if (state.editor != null) viewModel.closeEditor() else onBack()
            },
            onAdd = { viewModel.openEditor(null) },
            onOpen = viewModel::openEditor,
            onToggle = viewModel::toggleEnabled,
            onDismissNotice = viewModel::dismissNotice,
            editor = AutomationEditorActions(
                onChange = viewModel::updateDraft,
                onSave = viewModel::save,
                onCancel = viewModel::closeEditor,
                onDelete = viewModel::delete,
                onRunNow = viewModel::runNow,
                onRequestLocation = {
                    locationPermission.launch(
                        arrayOf(
                            Manifest.permission.ACCESS_COARSE_LOCATION,
                            Manifest.permission.ACCESS_FINE_LOCATION,
                        ),
                    )
                },
            ),
        ),
    )
}
