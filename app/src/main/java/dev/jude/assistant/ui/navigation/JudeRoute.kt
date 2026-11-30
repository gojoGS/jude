package dev.jude.assistant.ui.navigation

import kotlinx.serialization.Serializable

/**
 * Every destination in the single-activity shell.
 *
 * This catalog is the one place routes are declared: features register their own destinations
 * against these types in their own `NavGraphBuilder.<feature>Graph` extension, and the host
 * wires the graphs. Adding a screen means adding a type here and a `composable<T>` there.
 */
@Serializable
sealed interface JudeRoute {

    /** The assistant surface. Null opens the active conversation. */
    @Serializable
    data class Conversation(val conversationId: String? = null) : JudeRoute

    /** History, search, and the knowledge tab. */
    @Serializable
    data object Conversations : JudeRoute

    @Serializable
    data object Settings : JudeRoute

    @Serializable
    data object Connection : JudeRoute

    /** Manual endpoint override, reached from Connection. */
    @Serializable
    data object Backend : JudeRoute

    @Serializable
    data object Voice : JudeRoute

    /** Big two-button driving layout with spoken replies and no transcript. */
    @Serializable
    data object CarMode : JudeRoute

    /** Model and tool-step limit. Values are owned by the backend. */
    @Serializable
    data object Assistant : JudeRoute

    @Serializable
    data object Appearance : JudeRoute

    @Serializable
    data object Devices : JudeRoute

    @Serializable
    data object Automations : JudeRoute

    @Serializable
    data object Briefings : JudeRoute

    @Serializable
    data object NotificationRules : JudeRoute

    @Serializable
    data object Permissions : JudeRoute

    @Serializable
    data object Reliability : JudeRoute

    /** Which apps the assistant may read from the screen, and what it may do with them. */
    @Serializable
    data object ScreenAwareness : JudeRoute

    @Serializable
    data object Integrations : JudeRoute

    @Serializable
    data object Mcp : JudeRoute

    @Serializable
    data object Diagnostics : JudeRoute

    @Serializable
    data object Backup : JudeRoute

    @Serializable
    data object History : JudeRoute
}
