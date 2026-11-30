package dev.jude.assistant.ui.devices

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import dev.jude.assistant.ui.navigation.JudeRoute

/** Settings → Devices: paired phones and the rotate action for this one. */
fun NavGraphBuilder.devicesGraph(navController: NavHostController) {
    composable<JudeRoute.Devices> {
        DevicesRoute(
            onBack = { navController.popBackStack() },
            onOpenConnection = { navController.navigate(JudeRoute.Connection) },
        )
    }
}
