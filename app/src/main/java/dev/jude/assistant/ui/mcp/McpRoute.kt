package dev.jude.assistant.ui.mcp

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
internal fun McpRoute(
    onBack: () -> Unit,
    onOpenConnection: () -> Unit,
    viewModel: McpViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) {
        viewModel.onResume()
        onPauseOrDispose { }
    }
    val actions = remember(viewModel) {
        McpActions(
            retry = viewModel::retry,
            addServer = viewModel::addServer,
            editServer = viewModel::editServer,
            setEnabled = viewModel::setEnabled,
            requestDelete = viewModel::requestDelete,
            confirmDelete = viewModel::confirmDelete,
            cancelDelete = viewModel::cancelDelete,
            restart = viewModel::restart,
            openConnection = onOpenConnection,
            dismissForm = viewModel::dismissForm,
            changeName = viewModel::updateName,
            changeUrl = viewModel::updateUrl,
            changeToken = viewModel::updateToken,
            submitForm = viewModel::submitForm,
        )
    }
    McpScreen(state = state, onBack = onBack, actions = actions)
}
