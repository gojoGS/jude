package dev.jude.contracts

import kotlinx.serialization.Serializable

/**
 * One user-configured remote MCP server. The bearer token is written to the backend home only and
 * never appears in a response; [hasToken] is the whole of what the phone may know about it.
 */
@Serializable
data class McpServerDto(
    val id: String,
    val name: String,
    val url: String,
    val enabled: Boolean = true,
    val hasToken: Boolean = false,
    /** Best effort from the running agent; false when the catalog is unavailable. */
    val connected: Boolean = false,
    /** Real count from a `tools/list` probe; zero when the probe failed. */
    val toolCount: Int = 0,
    /** The probe's tool names, capped so a large catalog cannot bloat the response. */
    val toolNames: List<String> = emptyList(),
    /** True only when a `tools/list` probe succeeded, so zero can mean "no tools" or "unknown". */
    val toolsKnown: Boolean = false,
)

@Serializable
data class McpServersResponse(val servers: List<McpServerDto> = emptyList())

/**
 * One server in the diagnostics catalog: the built-in phone and feedback servers plus every server
 * the running agent reports. Tokens never appear here; only names and counts do.
 */
@Serializable
data class McpCatalogServer(
    val name: String,
    val connected: Boolean = false,
    val builtIn: Boolean = false,
    val toolCount: Int = 0,
    val toolNames: List<String> = emptyList(),
    /** False when the catalog could not be read, for example a local stdio server. */
    val toolsKnown: Boolean = false,
)

@Serializable
data class McpCatalogResponse(
    val servers: List<McpCatalogServer> = emptyList(),
    /** Sum of the known tool counts; unknown catalogs contribute nothing. */
    val totalTools: Int = 0,
)

@Serializable
data class McpServerCreate(
    val name: String = "",
    val url: String = "",
    val token: String? = null,
    val enabled: Boolean = true,
)

/**
 * A partial change. A missing or null field is left as it is; an empty token also leaves the saved
 * token untouched, because the phone never receives the current one to echo back.
 */
@Serializable
data class McpServerUpdate(
    val name: String? = null,
    val url: String? = null,
    val token: String? = null,
    val enabled: Boolean? = null,
)

/** What the explicit restart did, in words the phone can show without interpreting it. */
@Serializable
data class McpRestartResponse(val ok: Boolean = true, val message: String = "")
