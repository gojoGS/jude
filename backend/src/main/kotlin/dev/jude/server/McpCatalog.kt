package dev.jude.server

import dev.jude.contracts.FeedbackTools
import dev.jude.contracts.McpCatalogResponse
import dev.jude.contracts.McpCatalogServer

/**
 * The diagnostics catalog: the built-in phone and feedback servers, the user's remote servers with
 * a real `tools/list` probe, and any other server the running agent reports. A local stdio server
 * the backend has no command for is listed with its connection state but no invented tool names.
 */
internal suspend fun mcpCatalog(app: AppContext): McpCatalogResponse {
    val states = runCatching { app.bridge.mcpServers() }.getOrDefault(emptyMap())
    val servers = app.mcp.list()
    val listings = app.mcp.toolListings(servers)
    val entries = mutableListOf<McpCatalogServer>()

    entries += builtInEntry("phone", phoneServerTools.map { it.name }, states)
    entries += builtInEntry("feedback", FeedbackTools.all.map { it.name }, states)
    servers.forEach { server ->
        val listing = listings[server.id]
        entries += McpCatalogServer(
            name = server.name,
            connected = server.enabled && mcpState(states, server.name) == "connected",
            builtIn = false,
            toolCount = listing?.total ?: 0,
            toolNames = listing?.names.orEmpty(),
            toolsKnown = listing != null,
        )
    }
    // OpenCode loads user-global servers too; show them rather than pretending they do not exist.
    states.forEach { (name, state) ->
        if (entries.none { mcpNameKey(it.name) == mcpNameKey(name) }) {
            entries += McpCatalogServer(name = name, connected = state == "connected")
        }
    }
    return McpCatalogResponse(servers = entries, totalTools = entries.sumOf { it.toolCount })
}

private fun builtInEntry(
    name: String,
    tools: List<String>,
    states: Map<String, String>,
): McpCatalogServer = McpCatalogServer(
    name = name,
    connected = mcpState(states, name) == "connected",
    builtIn = true,
    toolCount = tools.size,
    toolNames = tools.take(MAX_CATALOG_NAMES),
    toolsKnown = true,
)

/** OpenCode normalizes names; match the same way so "Home Assistant" finds "home_assistant". */
internal fun mcpState(states: Map<String, String>, name: String): String? =
    states[name] ?: states.entries.firstOrNull { mcpNameKey(it.key) == mcpNameKey(name) }?.value

private const val MAX_CATALOG_NAMES = 50
