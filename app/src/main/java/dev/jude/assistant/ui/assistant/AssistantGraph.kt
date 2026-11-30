package dev.jude.assistant.ui.assistant

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import dev.jude.assistant.ui.navigation.JudeRoute

/** Model and limits, with values owned by the backend. */
fun NavGraphBuilder.assistantGraph(navController: NavHostController) {
    composable<JudeRoute.Assistant> {
        AssistantRoute(onBack = { navController.popBackStack() })
    }
}
