package dev.jude.assistant.ui.mcp

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import dev.jude.assistant.ui.navigation.JudeRoute

/** Settings → Tools: remote MCP servers, their forms, and the restart action. */
fun NavGraphBuilder.mcpGraph(navController: NavHostController) {
    composable<JudeRoute.Mcp> {
        McpRoute(
            onBack = { navController.popBackStack() },
            onOpenConnection = { navController.navigate(JudeRoute.Connection) },
        )
    }
}
