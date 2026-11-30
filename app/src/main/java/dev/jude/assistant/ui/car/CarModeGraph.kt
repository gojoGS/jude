package dev.jude.assistant.ui.car

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import dev.jude.assistant.ui.navigation.JudeRoute

/** Registers the car layout beside the conversation destination. */
fun NavGraphBuilder.carModeGraph(navController: NavHostController) {
    composable<JudeRoute.CarMode> {
        CarModeRoute(onExit = { navController.popBackStack() })
    }
}
