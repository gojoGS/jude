package dev.jude.server

import dev.jude.contracts.ToolDefinition
import dev.jude.contracts.ToolOutcome
import io.modelcontextprotocol.kotlin.sdk.server.Server
import io.modelcontextprotocol.kotlin.sdk.server.ServerOptions
import io.modelcontextprotocol.kotlin.sdk.types.CallToolResult
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import io.modelcontextprotocol.kotlin.sdk.types.ServerCapabilities
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import io.modelcontextprotocol.kotlin.sdk.types.Tool
import io.modelcontextprotocol.kotlin.sdk.types.ToolSchema
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull

/**
 * Wraps one shared catalog in an MCP server. Executing a tool is delegated to [call], so the catalog,
 * the transport, and the runtime that answers calls (phone relay, GitHub filing) stay separate.
 */
class McpToolServer(
    serverName: String,
    serverVersion: String,
    instructions: String,
    tools: List<ToolDefinition>,
    private val call: suspend (name: String, args: JsonObject) -> ToolOutcome,
) {
    val server: Server = Server(
        serverInfo = Implementation(name = serverName, version = serverVersion),
        options = ServerOptions(
            capabilities = ServerCapabilities(tools = ServerCapabilities.Tools(listChanged = false)),
        ),
        instructions = instructions,
    )

    init {
        for (tool in tools) {
            server.addTool(
                name = tool.name,
                description = tool.description,
                inputSchema = tool.inputSchema.toToolSchema(),
            ) { request ->
                val args = request.arguments ?: JsonObject(emptyMap())
                val outcome = call(tool.name, args)
                CallToolResult(
                    content = listOf(TextContent(outcome.render())),
                    isError = !outcome.ok,
                )
            }
        }
    }
}

/** The SDK models the input schema as properties + required; other keywords are inlined in values. */
private fun JsonObject.toToolSchema(): ToolSchema {
    val properties = this["properties"] as? JsonObject ?: buildJsonObject { }
    val required = (this["required"] as? JsonArray)
        ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        ?.takeIf { it.isNotEmpty() }
    return ToolSchema(properties = properties, required = required)
}

/** Everything the `jude` agent can reach on the existing phone MCP port. */
internal val phoneServerTools: List<ToolDefinition> =
    dev.jude.contracts.PhoneTools.all +
        dev.jude.contracts.MemoryTools.all +
        dev.jude.contracts.NotesTools.all +
        dev.jude.contracts.ConversationTools.all +
        dev.jude.contracts.WeatherTools.all +
        dev.jude.contracts.FileTools.all

internal val phoneServerInstructions: String =
    dev.jude.contracts.PhoneTools.instructions + " " +
        dev.jude.contracts.MemoryTools.instructions + " " +
        dev.jude.contracts.NotesTools.instructions + " " +
        dev.jude.contracts.ConversationTools.instructions + " " +
        dev.jude.contracts.WeatherTools.instructions + " " +
        dev.jude.contracts.FileTools.instructions

fun phoneToolServer(call: suspend (String, JsonObject) -> ToolOutcome) = McpToolServer(
    serverName = "jude-phone",
    serverVersion = "0.1.0",
    instructions = phoneServerInstructions,
    tools = phoneServerTools,
    call = call,
)

fun feedbackToolServer(call: suspend (String, JsonObject) -> ToolOutcome) = McpToolServer(
    serverName = "jude-feedback",
    serverVersion = "0.1.0",
    instructions = dev.jude.contracts.FeedbackTools.instructions,
    tools = dev.jude.contracts.FeedbackTools.all,
    call = call,
)

/** Kept for catalog tests: fails loudly if a schema would be dropped by the SDK mapping. */
internal fun ToolDefinition.schemaIsObject(): Boolean =
    (inputSchema["type"] as? JsonPrimitive)?.contentOrNull == "object"
