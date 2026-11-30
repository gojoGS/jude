package dev.jude.assistant.ui.automations

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import dev.jude.assistant.ui.navigation.JudeRoute

/** Proactive → Automations: the list and its in-screen editor. */
fun NavGraphBuilder.automationsGraph(navController: NavHostController) {
    composable<JudeRoute.Automations> {
        AutomationsRoute(onBack = { navController.popBackStack() })
    }
}
