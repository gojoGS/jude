package dev.jude.server

import dev.jude.contracts.ErrorBody
import dev.jude.contracts.McpRestartResponse
import dev.jude.contracts.McpServerCreate
import dev.jude.contracts.McpServerUpdate
import dev.jude.contracts.McpServersResponse
import dev.jude.contracts.OkBody
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.slf4j.Logger

/**
 * The MCP routes, split from the main table to keep that file under its size budget. Tokens go in
 * and never come back out; `/mcp/catalog` carries names and counts only.
 */
internal fun Route.mcpRoutes(app: AppContext, log: Logger) {
    get("/mcp/servers") {
        respondMcpServers(call, app)
    }

    get("/mcp/catalog") {
        call.respond(HttpStatusCode.OK, mcpCatalog(app))
    }

    post("/mcp/servers") {
        val body = runCatching { call.receive<McpServerCreate>() }.getOrNull()
            ?: return@post call.respond(
                HttpStatusCode.BadRequest,
                ErrorBody("a JSON body with name and url is required"),
            )
        respondMcpSave(call, app.mcp.add(body), HttpStatusCode.Created)
    }

    patch("/mcp/servers/{id}") {
        updateMcpServer(call, app)
    }

    put("/mcp/servers/{id}") {
        updateMcpServer(call, app)
    }

    delete("/mcp/servers/{id}") {
        val id = call.parameters["id"].orEmpty()
        if (!app.mcp.delete(id)) {
            return@delete call.respond(HttpStatusCode.NotFound, ErrorBody("MCP server not found"))
        }
        call.respond(HttpStatusCode.OK, OkBody(ok = true))
    }

    post("/mcp/restart") {
        // Stopping the child waits for the port to be released; keep that off the event loop.
        val failure = runCatching {
            withContext(Dispatchers.IO) { app.bridge.restart() }
        }.exceptionOrNull()
        if (failure == null) {
            app.mcp.invalidateToolCache()
            call.respond(
                HttpStatusCode.OK,
                McpRestartResponse(
                    ok = true,
                    message = "OpenCode is restarting; the enabled MCP servers reconnect shortly.",
                ),
            )
        } else {
            log.warn("OpenCode restart failed: {}", failure.message)
            call.respond(
                HttpStatusCode.InternalServerError,
                ErrorBody("could not restart OpenCode: ${failure.message ?: "unknown error"}"),
            )
        }
    }
}

private suspend fun respondMcpServers(call: ApplicationCall, app: AppContext) {
    val states = runCatching { app.bridge.mcpServers() }.getOrDefault(emptyMap())
    val servers = app.mcp.list()
    val listings = app.mcp.toolListings(servers)
    val rows = servers.map { server ->
        val connected = server.enabled && mcpState(states, server.name) == "connected"
        val listing = listings[server.id]
        server.toDto(
            connected = connected,
            toolCount = listing?.total ?: 0,
            toolNames = listing?.names.orEmpty(),
            toolsKnown = listing != null,
        )
    }
    call.respond(HttpStatusCode.OK, McpServersResponse(rows))
}

private suspend fun respondMcpSave(
    call: ApplicationCall,
    result: McpSaveResult,
    success: HttpStatusCode,
) {
    when (result) {
        is McpSaveResult.Saved -> call.respond(success, result.server.toDto(connected = false, toolCount = 0))
        is McpSaveResult.Invalid -> call.respond(HttpStatusCode.BadRequest, ErrorBody(result.message))
        is McpSaveResult.Duplicate -> call.respond(HttpStatusCode.Conflict, ErrorBody(result.message))
        is McpSaveResult.Unreachable -> call.respond(HttpStatusCode.BadGateway, ErrorBody(result.message))
        McpSaveResult.NotFound -> call.respond(HttpStatusCode.NotFound, ErrorBody("MCP server not found"))
    }
}

private suspend fun updateMcpServer(call: ApplicationCall, app: AppContext) {
    val id = call.parameters["id"].orEmpty()
    val body = runCatching { call.receive<McpServerUpdate>() }.getOrNull()
        ?: return call.respond(HttpStatusCode.BadRequest, ErrorBody("a JSON body is required"))
    respondMcpSave(call, app.mcp.update(id, body), HttpStatusCode.OK)
}
