package dev.jude.assistant.ui.backup

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import dev.jude.assistant.ui.navigation.JudeRoute

/** Back up and restore: export, preview, counts, save or share, and the weekly copy. */
fun NavGraphBuilder.backupGraph(navController: NavHostController) {
    composable<JudeRoute.Backup> {
        BackupRoute(onBack = { navController.popBackStack() })
    }
}
