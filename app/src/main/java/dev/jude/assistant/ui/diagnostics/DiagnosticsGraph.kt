package dev.jude.assistant.ui.diagnostics

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import dev.jude.assistant.ui.navigation.JudeRoute

/** Read-only diagnostics snapshot and the copied report. */
fun NavGraphBuilder.diagnosticsGraph(navController: NavHostController) {
    composable<JudeRoute.Diagnostics> {
        DiagnosticsRoute(onBack = { navController.popBackStack() })
    }
}
