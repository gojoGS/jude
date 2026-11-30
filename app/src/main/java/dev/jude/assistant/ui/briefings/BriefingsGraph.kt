package dev.jude.assistant.ui.briefings

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import dev.jude.assistant.ui.navigation.JudeRoute

/** Registers the briefings destination; the shell host calls this with its controller. */
fun NavGraphBuilder.briefingsGraph(navController: NavHostController) {
    composable<JudeRoute.Briefings> {
        BriefingsRoute(onBack = { navController.popBackStack() })
    }
}
