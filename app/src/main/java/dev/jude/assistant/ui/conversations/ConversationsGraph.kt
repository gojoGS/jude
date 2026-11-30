package dev.jude.assistant.ui.conversations

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import dev.jude.assistant.ui.navigation.JudeRoute

/**
 * History, search, and the knowledge tab.
 *
 * The list sits one step left of a conversation, so opening a row replaces the pair on the stack
 * the way finishing the activity revealed the conversation underneath it.
 */
fun NavGraphBuilder.conversationsGraph(navController: NavHostController) {
    composable<JudeRoute.Conversations> {
        ConversationsRoute(
            onBack = { navController.popBackStack() },
            onOpenConversation = { conversationId ->
                navController.navigate(JudeRoute.Conversation(conversationId)) {
                    popUpTo<JudeRoute.Conversation> { inclusive = true }
                    launchSingleTop = true
                }
            },
        )
    }
}
