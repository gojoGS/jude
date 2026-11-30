package dev.jude.assistant.backend

import java.io.IOException
import java.util.concurrent.Executors
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * One remote MCP server as the list route describes it. There is deliberately no token field:
 * the backend answers with `hasToken`, and the stored token never reaches the phone.
 */
data class McpServerRow(
    val id: String,
    val name: String,
    val url: String,
    val enabled: Boolean,
    val hasToken: Boolean,
    val connected: Boolean,
    val toolCount: Int,
    val toolNames: List<String> = emptyList(),
    val toolsKnown: Boolean = false,
)

/** One row of the diagnostics catalog; [builtIn] marks the phone and feedback servers. */
data class McpCatalogEntryRow(
    val name: String,
    val connected: Boolean,
    val builtIn: Boolean,
    val toolCount: Int,
    val toolNames: List<String>,
    val toolsKnown: Boolean,
)

data class McpCatalogRow(
    val servers: List<McpCatalogEntryRow>,
    val totalTools: Int,
)

internal object McpServersJson {

    fun parse(raw: String): List<McpServerRow> {
        val root = JSONObject(raw)
        val array = root.optJSONArray("servers") ?: JSONArray()
        return buildList {
            for (index in 0 until array.length()) {
                array.optJSONObject(index)?.let { item -> item(item)?.let(::add) }
            }
        }
    }

    fun parseOne(raw: String): McpServerRow? = runCatching { item(JSONObject(raw)) }.getOrNull()

    private fun item(item: JSONObject): McpServerRow? {
        val id = item.optString("id").trim()
        if (id.isEmpty()) return null
        val toolCount = item.optInt("toolCount", 0).coerceAtLeast(0)
        val names = item.optJSONArray("toolNames")?.let { array ->
            buildList {
                for (index in 0 until array.length()) {
                    val name = array.optString(index).trim()
                    if (name.isNotEmpty()) add(name)
                }
            }
        }.orEmpty()
        return McpServerRow(
            id = id,
            name = item.optString("name").trim().ifEmpty { id },
            url = item.optString("url").trim(),
            enabled = item.optBoolean("enabled", true),
            hasToken = item.optBoolean("hasToken", false),
            connected = item.optBoolean("connected", false),
            toolCount = toolCount,
            toolNames = names,
            toolsKnown = item.optBoolean("toolsKnown", toolCount > 0),
        )
    }
}

internal object McpCatalogJson {

    fun parse(raw: String): McpCatalogRow {
        val root = JSONObject(raw)
        val array = root.optJSONArray("servers") ?: JSONArray()
        val servers = buildList {
            for (index in 0 until array.length()) {
                array.optJSONObject(index)?.let { item ->
                    val name = item.optString("name").trim()
                    if (name.isNotEmpty()) add(entry(name, item))
                }
            }
        }
        return McpCatalogRow(
            servers = servers,
            totalTools = root.optInt("totalTools", 0).coerceAtLeast(0),
        )
    }

    private fun entry(name: String, item: JSONObject): McpCatalogEntryRow {
        val names = item.optJSONArray("toolNames")?.let { array ->
            buildList {
                for (index in 0 until array.length()) {
                    val tool = array.optString(index).trim()
                    if (tool.isNotEmpty()) add(tool)
                }
            }
        }.orEmpty()
        return McpCatalogEntryRow(
            name = name,
            connected = item.optBoolean("connected", false),
            builtIn = item.optBoolean("builtIn", false),
            toolCount = item.optInt("toolCount", 0).coerceAtLeast(0),
            toolNames = names,
            toolsKnown = item.optBoolean("toolsKnown", false),
        )
    }
}

/**
 * Network half of Settings → Tools. One background thread, like [DevicesApi]; callbacks run there
 * and the screen posts to the main thread itself.
 */
object McpServersApi {

    private val JSON = "application/json".toMediaType()

    private val io = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "jude-mcp").apply { isDaemon = true }
    }

    fun list(connection: BackendConnection, callback: (Result<List<McpServerRow>>) -> Unit) {
        execute(connection, { BackendHttp.request(it, "/mcp/servers").get().build() }) { result ->
            callback(
                result.mapCatching {
                    runCatching { McpServersJson.parse(it) }.getOrElse {
                        throw IOException("The laptop sent an unreadable MCP server list.")
                    }
                },
            )
        }
    }

    fun catalog(connection: BackendConnection, callback: (Result<McpCatalogRow>) -> Unit) {
        execute(connection, { BackendHttp.request(it, "/mcp/catalog").get().build() }) { result ->
            callback(
                result.mapCatching {
                    runCatching { McpCatalogJson.parse(it) }.getOrElse {
                        throw IOException("The laptop sent an unreadable MCP catalog.")
                    }
                },
            )
        }
    }

    fun add(
        connection: BackendConnection,
        name: String,
        url: String,
        token: String?,
        callback: (Result<McpServerRow>) -> Unit,
    ) {
        val body = JSONObject()
            .put("name", name)
            .put("url", url)
        token?.trim()?.takeIf { it.isNotEmpty() }?.let { body.put("token", it) }
        execute(
            connection,
            { BackendHttp.request(it, "/mcp/servers").post(body.toString().toRequestBody(JSON)).build() },
        ) { result -> callback(result.mapParsedServer()) }
    }

    fun update(
        connection: BackendConnection,
        id: String,
        name: String? = null,
        url: String? = null,
        token: String? = null,
        enabled: Boolean? = null,
        callback: (Result<McpServerRow>) -> Unit,
    ) {
        val body = JSONObject()
        name?.let { body.put("name", it) }
        url?.let { body.put("url", it) }
        token?.trim()?.takeIf { it.isNotEmpty() }?.let { body.put("token", it) }
        enabled?.let { body.put("enabled", it) }
        execute(
            connection,
            {
                BackendHttp.request(it, "/mcp/servers/$id")
                    .method("PATCH", body.toString().toRequestBody(JSON))
                    .build()
            },
        ) { result -> callback(result.mapParsedServer()) }
    }

    fun delete(connection: BackendConnection, id: String, callback: (Result<Unit>) -> Unit) {
        execute(connection, { BackendHttp.request(it, "/mcp/servers/$id").delete().build() }) { result ->
            callback(result.mapCatching { Unit })
        }
    }

    fun restart(connection: BackendConnection, callback: (Result<String>) -> Unit) {
        val body: RequestBody = "{}".toRequestBody(JSON)
        execute(
            connection,
            { BackendHttp.request(it, "/mcp/restart").post(body).build() },
        ) { result ->
            callback(
                result.mapCatching {
                    runCatching { JSONObject(it).optString("message").trim() }.getOrNull()
                        ?.takeIf { message -> message.isNotEmpty() }
                        ?: "Restart requested."
                },
            )
        }
    }

    private fun Result<String>.mapParsedServer(): Result<McpServerRow> = mapCatching {
        runCatching { McpServersJson.parseOne(it) }.getOrNull()
            ?: throw IOException("The laptop sent an unreadable MCP server.")
    }

    private fun execute(
        connection: BackendConnection,
        build: (BackendConnection) -> Request,
        callback: (Result<String>) -> Unit,
    ) {
        io.execute {
            val client = BackendHttp.client(
                connection,
                connectTimeoutMs = 5_000,
                readTimeoutMs = 20_000,
                callTimeoutMs = 25_000,
            )
            try {
                client.newCall(build(connection)).execute().use { response ->
                    val text = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        callback(Result.failure(IOException(errorMessage(response.code, text))))
                    } else {
                        callback(Result.success(text))
                    }
                }
            } catch (
                // The IO callback reports any failure to its caller as Result.failure.
                @Suppress("TooGenericExceptionCaught") expected: Exception,
            ) {
                callback(Result.failure(expected))
            }
        }
    }

    /** A plain sentence, preferring the backend's own reason when it sent one. */
    internal fun errorMessage(status: Int, body: String): String {
        val reason = runCatching { JSONObject(body).optString("error").trim() }.getOrNull()
            ?.takeIf { it.isNotEmpty() }
        return when (status) {
            401 -> "The laptop rejected this phone's token. Pair again in Connection."
            404 -> reason ?: "That MCP server no longer exists."
            409 -> reason ?: "A server with that name already exists."
            502 -> reason ?: "The laptop could not reach that URL."
            else -> reason ?: "The laptop answered HTTP $status."
        }
    }
}
