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
    /** Best effort; zero when the agent does not expose a tool catalog. */
    val toolCount: Int = 0,
)

@Serializable
data class McpServersResponse(val servers: List<McpServerDto> = emptyList())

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
