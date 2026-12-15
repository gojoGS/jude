package dev.jude.assistant.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import dev.jude.assistant.ui.assistant.assistantGraph
import dev.jude.assistant.ui.automations.automationsGraph
import dev.jude.assistant.ui.backup.backupGraph
import dev.jude.assistant.ui.briefings.briefingsGraph
import dev.jude.assistant.ui.car.carModeGraph
import dev.jude.assistant.ui.conversation.ConversationEntry
import dev.jude.assistant.ui.conversation.conversationGraph
import dev.jude.assistant.ui.conversations.conversationsGraph
import dev.jude.assistant.ui.devices.devicesGraph
import dev.jude.assistant.ui.diagnostics.diagnosticsGraph
import dev.jude.assistant.ui.mcp.mcpGraph
import dev.jude.assistant.ui.rules.notificationRulesGraph
import dev.jude.assistant.ui.settings.ReliabilityAttentionHost
import dev.jude.assistant.ui.settings.settingsGraph
import dev.jude.assistant.ui.theme.LocalJudeTheme

/**
 * The Compose host. Each feature registers its own graph; the conversation is the start
 * destination, and the one-shot [startEntry] from the host's Intent is handed to it.
 */
@Composable
fun JudeNavHost(
    navController: NavHostController,
    startEntry: ConversationEntry,
    modifier: Modifier = Modifier,
    startRoute: JudeRoute? = null,
    onStartEntryConsumed: () -> Unit = {},
) {
    // The entry can be consumed after the first composition; the destination must not change.
    val startDestination = remember {
        (startRoute as? JudeRoute.Conversation) ?: JudeRoute.Conversation(startEntry.conversationId)
    }
    // The graph is built once, so it captures a stable state holder rather than the current value.
    // A later intent updates the holder and the conversation destination recomposes.
    val entryState = rememberUpdatedState(startEntry)
    val consumedRef = rememberUpdatedState(onStartEntryConsumed)
    val consumed: () -> Unit = remember(consumedRef) { { consumedRef.value() } }
    // A route that arrived with the intent opens after the host is ready; the back stack keeps
    // the conversation underneath so back always lands somewhere sensible.
    if (startRoute != null && startRoute !is JudeRoute.Conversation) {
        LaunchedEffect(startRoute) { navController.navigate(startRoute) }
    }
    val motion = LocalJudeTheme.current.motion
    NavHost(
        navController = navController,
        startDestination = startDestination,
        modifier = modifier,
        enterTransition = { judeEnterTransition(motion) },
        exitTransition = { judeExitTransition(motion) },
        popEnterTransition = { judePopEnterTransition(motion) },
        popExitTransition = { judePopExitTransition(motion) },
    ) {
        settingsGraph(navController)
        automationsGraph(navController)
        briefingsGraph(navController)
        notificationRulesGraph(navController)
        conversationGraph(navController, entryState, consumed)
        carModeGraph(navController)
        conversationsGraph(navController)
        devicesGraph(navController)
        mcpGraph(navController)
        diagnosticsGraph(navController)
        backupGraph(navController)
        assistantGraph(navController)
    }
    // First-run checklist and post-reboot reset notice; a dialog window, never a route.
    ReliabilityAttentionHost()
}

