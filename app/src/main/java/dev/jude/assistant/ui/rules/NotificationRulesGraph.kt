package dev.jude.assistant.ui.rules

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import dev.jude.assistant.ui.navigation.JudeRoute

/** Registers the notification-rules destination; the shell host calls this with its controller. */
fun NavGraphBuilder.notificationRulesGraph(navController: NavHostController) {
    composable<JudeRoute.NotificationRules> {
        NotificationRulesRoute(
            onBack = { navController.popBackStack() },
            onOpenBriefings = { navController.navigate(JudeRoute.Briefings) },
        )
    }
}
