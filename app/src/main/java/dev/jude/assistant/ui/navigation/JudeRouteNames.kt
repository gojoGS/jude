package dev.jude.assistant.ui.navigation

/**
 * Names for destinations that arrive from outside the Compose tree: notifications, widgets, the
 * tile, and the debug harness all need to open a specific screen by a stable string.
 *
 * Unknown names return null and the shell opens on the conversation, so a notification produced
 * by an older build can never crash a newer one.
 */
internal object JudeRouteNames {

    const val EXTRA_ROUTE = "jude.route"

    private val byName: Map<String, JudeRoute> = mapOf(
        "conversation" to JudeRoute.Conversation(),
        "conversations" to JudeRoute.Conversations,
        "settings" to JudeRoute.Settings,
        "connection" to JudeRoute.Connection,
        "backend" to JudeRoute.Backend,
        "voice" to JudeRoute.Voice,
        "car" to JudeRoute.CarMode,
        "assistant" to JudeRoute.Assistant,
        "appearance" to JudeRoute.Appearance,
        "devices" to JudeRoute.Devices,
        "automations" to JudeRoute.Automations,
        "briefings" to JudeRoute.Briefings,
        "rules" to JudeRoute.NotificationRules,
        "permissions" to JudeRoute.Permissions,
        "reliability" to JudeRoute.Reliability,
        "screen_awareness" to JudeRoute.ScreenAwareness,
        "integrations" to JudeRoute.Integrations,
        "mcp" to JudeRoute.Mcp,
        "diagnostics" to JudeRoute.Diagnostics,
        "backup" to JudeRoute.Backup,
        "history" to JudeRoute.History,
    )

    fun from(name: String?): JudeRoute? = byName[name?.trim()?.lowercase()]
}
