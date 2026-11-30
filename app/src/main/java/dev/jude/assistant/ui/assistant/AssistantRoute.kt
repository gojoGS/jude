package dev.jude.assistant.ui.assistant

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@Composable
internal fun AssistantRoute(
    onBack: () -> Unit,
    viewModel: AssistantViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) {
        viewModel.onResume()
        onPauseOrDispose { }
    }
    val actions = remember(viewModel) {
        AssistantActions(
            retry = viewModel::retry,
            updateQuery = viewModel::updateQuery,
            selectModel = viewModel::selectModel,
            useAgentModel = viewModel::useAgentModel,
            setInstructionsDraft = viewModel::setInstructionsDraft,
            saveInstructions = viewModel::saveInstructions,
            clearInstructions = viewModel::clearInstructions,
            openSteps = viewModel::openStepsDialog,
            dismissSteps = viewModel::dismissStepsDialog,
            updateStepsInput = viewModel::updateStepsInput,
            saveSteps = viewModel::saveSteps,
        )
    }
    AssistantScreen(state = state, onBack = onBack, actions = actions)
}
