package dev.jude.assistant.ui.devices

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
internal fun DevicesRoute(
    onBack: () -> Unit,
    onOpenConnection: () -> Unit,
    viewModel: DevicesViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) {
        viewModel.onResume()
        onPauseOrDispose { }
    }
    DevicesScreen(
        state = state,
        onBack = onBack,
        onRetry = viewModel::retry,
        onRequestRotate = viewModel::requestRotate,
        onConfirmRotate = viewModel::confirmRotate,
        onCancelRotate = viewModel::cancelRotate,
        onOpenConnection = onOpenConnection,
    )
}
