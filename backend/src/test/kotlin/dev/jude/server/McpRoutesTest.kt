package dev.jude.server

import dev.jude.contracts.ErrorBody
import dev.jude.contracts.JudeJson
import dev.jude.contracts.McpRestartResponse
import dev.jude.contracts.McpCatalogResponse
import dev.jude.contracts.McpServerCreate
import dev.jude.contracts.McpServerDto
import dev.jude.contracts.McpServerUpdate
import dev.jude.contracts.McpServersResponse
import dev.jude.contracts.ModelOption
import dev.jude.contracts.ModelSelection
import dev.jude.contracts.UsageStats
import io.ktor.client.HttpClient
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class McpRoutesTest {

    private class FakeGateway : OcGateway {
        var states: Map<String, String> = emptyMap()
        var restarts = 0
        var restartFailure: Exception? = null

        override suspend fun waitForTools(timeoutMs: Long) = true
        override suspend fun createSession(): String = "sess"
        override suspend fun sessionAlive(sessionId: String): Boolean = true
        override suspend fun prompt(sessionId: String, text: String, files: List<JsonObject>) =
            OcResponse(true, 200, JsonObject(emptyMap()), "")
        override suspend fun interrupt(sessionId: String) = OcResponse(true, 200, JsonObject(emptyMap()), "")
        override suspend fun sessionTitle(sessionId: String): String? = null
        override suspend fun models(): List<ModelOption>? = emptyList()
        override suspend fun agent(name: String): AgentDetails? = null
        override suspend fun switchModel(sessionId: String, model: ModelSelection): Boolean = true
        override suspend fun usage(sessionId: String, sinceMs: Long): UsageStats? = null
        override suspend fun mcpServers(): Map<String, String> = states
        override fun restart() {
            restarts++
            restartFailure?.let { throw it }
        }
    }

    private class FixedProbe(var failure: String? = null) : McpProbe {
        var calls = 0
        var lastToken: String? = null

        override suspend fun check(url: String, token: String?): String? {
            calls++
            lastToken = token
            return failure
        }
    }

    private class FakeToolProbe : McpToolProbe {
        val listings = mutableMapOf<String, McpToolListing?>()
        var calls = 0

        override suspend fun list(server: RemoteMcpServer): McpToolListing? {
            calls++
            return listings[server.name]
        }
    }

    private class Fixture(
        val app: AppContext,
        val gateway: FakeGateway,
        val probe: FixedProbe,
        val tools: FakeToolProbe,
        val writes: () -> Int,
    )

    private fun testConfig(dir: Path) = ServerConfig(
        bind = "127.0.0.1",
        port = 0,
        token = BOOTSTRAP,
        configFile = dir.resolve("config.json"),
        home = dir,
        workspace = dir,
        opencodePort = 4097,
        opencodeCommand = "opencode",
        agent = "jude",
        mcpPort = 8788,
        feedbackMcpPort = 8789,
        feedbackRepo = "gojoGS/jude",
        githubToken = null,
        attachmentsDir = dir.resolve("attachments"),
        databaseFile = dir.resolve("state.db"),
        localProperties = null,
        requestTimeoutMs = 5_000,
        turnIdleTimeoutMs = 5_000,
        pairingFile = dir.resolve("pairing.txt"),
    )

    private fun withApp(block: suspend (ApplicationTestBuilder, Fixture) -> Unit) = runTest {
        val dir = Files.createTempDirectory("jude-mcp-route")
        val database = Database.open(dir.resolve("state.db"))
        val config = testConfig(dir)
        val gateway = FakeGateway()
        val probe = FixedProbe()
        val toolProbe = FakeToolProbe()
        var writes = 0
        val app = AppContext(
            config = config,
            database = database,
            devices = Devices(database),
            pairing = PairingCodes(config.pairingFile),
            readiness = Readiness().apply {
                opencode.set(true)
                events.set(true)
                tools.set(true)
            },
            device = DeviceChannel(),
            bridge = gateway,
            sessions = Sessions(database, gateway),
            turns = TurnRegistry(),
            attachments = Attachments(dir.resolve("attachments"), database),
            soniox = SonioxKeys(config),
            limits = Limits(),
            settings = AssistantSettingsService(config, gateway, dir.resolve("settings.json")),
            scope = this,
            memory = MemoryService(database),
            notes = NotesService(database),
            mcp = McpServers(
                config.mcpFile,
                probe,
                onChange = { writes++ },
                toolCatalog = McpToolCatalog(probe = toolProbe),
            ),
        )
        try {
            testApplication {
                application { module(app) }
                block(this, Fixture(app, gateway, probe, toolProbe) { writes })
            }
        } finally {
            database.close()
        }
    }

    private fun io.ktor.client.request.HttpRequestBuilder.bearer(token: String) {
        header(HttpHeaders.Authorization, "Bearer $token")
    }

    private fun io.ktor.client.request.HttpRequestBuilder.json() {
        contentType(ContentType.Application.Json)
    }

    private suspend fun HttpClient.create(
        name: String,
        url: String = "https://example.test/mcp",
        token: String? = null,
        auth: String = BOOTSTRAP,
    ): HttpResponse = post("/mcp/servers") {
        bearer(auth)
        json()
        setBody(JudeJson.encodeToString(McpServerCreate.serializer(), McpServerCreate(name, url, token)))
    }

    private suspend fun HttpClient.update(
        id: String,
        body: McpServerUpdate,
        auth: String = BOOTSTRAP,
        usePut: Boolean = false,
    ): HttpResponse {
        val encode = JudeJson.encodeToString(McpServerUpdate.serializer(), body)
        return if (usePut) {
            put("/mcp/servers/$id") {
                bearer(auth)
                json()
                setBody(encode)
            }
        } else {
            patch("/mcp/servers/$id") {
                bearer(auth)
                json()
                setBody(encode)
            }
        }
    }

    private suspend fun HttpClient.servers(auth: String = BOOTSTRAP): McpServersResponse {
        val response = get("/mcp/servers") { bearer(auth) }
        assertEquals(HttpStatusCode.OK, response.status)
        return JudeJson.decodeFromString(response.bodyAsText())
    }

    @Test
    fun `every server route requires a paired token`() = withApp { builder, _ ->
        val client = builder.client
        assertEquals(HttpStatusCode.Unauthorized, client.get("/mcp/servers").status)
        assertEquals(HttpStatusCode.Unauthorized, client.post("/mcp/servers") { json() }.status)
        assertEquals(HttpStatusCode.Unauthorized, client.patch("/mcp/servers/x") { json() }.status)
        assertEquals(HttpStatusCode.Unauthorized, client.put("/mcp/servers/x") { json() }.status)
        assertEquals(HttpStatusCode.Unauthorized, client.delete("/mcp/servers/x").status)
        assertEquals(HttpStatusCode.Unauthorized, client.get("/mcp/catalog").status)
        assertEquals(HttpStatusCode.Unauthorized, client.post("/mcp/restart").status)
    }

    @Test
    fun `create distinguishes a bad url, an unreachable host, a duplicate, and success`() = withApp { builder, fixture ->
        val client = builder.client

        val bad = client.create("Broken", url = "not-a-url")
        assertEquals(HttpStatusCode.BadRequest, bad.status)
        assertTrue(JudeJson.decodeFromString<ErrorBody>(bad.bodyAsText()).error.isNotBlank())
        assertEquals(0, fixture.probe.calls)

        fixture.probe.failure = "connection refused"
        val unreachable = client.create("Remote", token = "do-not-leak")
        assertEquals(HttpStatusCode.BadGateway, unreachable.status)
        val unreachableBody = unreachable.bodyAsText()
        assertTrue(unreachableBody.contains("could not reach"))
        assertFalse(unreachableBody.contains("do-not-leak"))
        assertTrue(fixture.app.mcp.list().isEmpty())

        fixture.probe.failure = null
        val created = client.create("Home Assistant", token = "s3cret")
        assertEquals(HttpStatusCode.Created, created.status)
        val createdBody = created.bodyAsText()
        val dto = JudeJson.decodeFromString<McpServerDto>(createdBody)
        assertEquals("Home Assistant", dto.name)
        assertTrue(dto.hasToken)
        assertFalse(createdBody.contains("s3cret"))

        val duplicate = client.create("home assistant")
        assertEquals(HttpStatusCode.Conflict, duplicate.status)
        assertEquals(1, fixture.app.mcp.list().size)
        assertEquals(1, fixture.writes())
    }

    @Test
    fun `list reports agent state, the token only as hasToken, and honours the enable switch`() =
        withApp { builder, fixture ->
            val client = builder.client
            assertEquals(HttpStatusCode.Created, client.create("Home Assistant", token = "s3cret").status)
            fixture.gateway.states = mapOf("Home Assistant" to "connected")
            fixture.tools.listings["Home Assistant"] = McpToolListing(listOf("light_on", "light_off"), 2)

            val listed = client.servers()
            val server = listed.servers.single()
            assertTrue(server.hasToken)
            assertTrue(server.enabled)
            assertTrue(server.connected)
            assertTrue(server.toolsKnown)
            assertEquals(2, server.toolCount)
            assertEquals(listOf("light_on", "light_off"), server.toolNames)
            assertFalse(client.get("/mcp/servers") { bearer(BOOTSTRAP) }.bodyAsText().contains("s3cret"))

            val off = client.update(server.id, McpServerUpdate(enabled = false))
            assertEquals(HttpStatusCode.OK, off.status)
            assertFalse(JudeJson.decodeFromString<McpServerDto>(off.bodyAsText()).enabled)
            assertFalse(client.servers().servers.single().connected, "a disabled server is never connected")
        }

    @Test
    fun `list reports a failed probe honestly instead of inventing tools`() = withApp { builder, fixture ->
        val client = builder.client
        assertEquals(HttpStatusCode.Created, client.create("Flaky", token = "s3cret").status)
        fixture.gateway.states = mapOf("Flaky" to "connected")

        val server = client.servers().servers.single()
        assertTrue(server.connected, "the agent can still hold a live connection")
        assertFalse(server.toolsKnown, "a failed probe leaves the catalog unknown")
        assertEquals(0, server.toolCount)
        assertTrue(server.toolNames.isEmpty())
    }

    @Test
    fun `catalog lists built-ins and probed names with a real total`() = withApp { builder, fixture ->
        val client = builder.client
        assertEquals(HttpStatusCode.Created, client.create("Home Assistant", token = "s3cret").status)
        fixture.gateway.states = mapOf(
            "phone" to "connected",
            "feedback" to "connected",
            "Home Assistant" to "connected",
        )
        fixture.tools.listings["Home Assistant"] = McpToolListing(listOf("light_on"), 1)

        val response = client.get("/mcp/catalog") { bearer(BOOTSTRAP) }
        assertEquals(HttpStatusCode.OK, response.status)
        val body = response.bodyAsText()
        assertFalse(body.contains("s3cret"))
        val catalog = JudeJson.decodeFromString<McpCatalogResponse>(body)
        val phone = catalog.servers.first { it.name == "phone" }
        assertTrue(phone.builtIn)
        assertTrue(phone.connected)
        assertTrue(phone.toolsKnown)
        assertEquals(phoneServerTools.size, phone.toolCount)
        assertTrue(phone.toolNames.size <= 50)

        val home = catalog.servers.first { it.name == "Home Assistant" }
        assertFalse(home.builtIn)
        assertTrue(home.connected)
        assertEquals(listOf("light_on"), home.toolNames)
        assertEquals(1, home.toolCount)

        assertEquals(catalog.servers.sumOf { it.toolCount }, catalog.totalTools)
        assertEquals(phoneServerTools.size + dev.jude.contracts.FeedbackTools.all.size + 1, catalog.totalTools)
    }

    @Test
    fun `update supports patch and put, changes the token, and reports an unknown id`() = withApp { builder, fixture ->
        val client = builder.client
        val created = JudeJson.decodeFromString<McpServerDto>(
            client.create("Old", token = "old-token").bodyAsText(),
        )

        val patched = client.update(
            created.id,
            McpServerUpdate(name = "New", url = "https://new.example.test/mcp", token = "new-token"),
        )
        assertEquals(HttpStatusCode.OK, patched.status)
        val renamed = JudeJson.decodeFromString<McpServerDto>(patched.bodyAsText())
        assertEquals("New", renamed.name)
        assertEquals("https://new.example.test/mcp", renamed.url)
        assertTrue(renamed.hasToken)
        assertEquals("new-token", fixture.probe.lastToken)

        val toggled = client.update(created.id, McpServerUpdate(enabled = false), usePut = true)
        assertEquals(HttpStatusCode.OK, toggled.status)
        assertFalse(JudeJson.decodeFromString<McpServerDto>(toggled.bodyAsText()).enabled)

        assertEquals(
            HttpStatusCode.NotFound,
            client.update("missing", McpServerUpdate(name = "X")).status,
        )
    }

    @Test
    fun `delete removes the server and a repeated delete is not found`() = withApp { builder, fixture ->
        val client = builder.client
        val created = JudeJson.decodeFromString<McpServerDto>(client.create("Gone").bodyAsText())

        val deleted = client.delete("/mcp/servers/${created.id}") { bearer(BOOTSTRAP) }
        assertEquals(HttpStatusCode.OK, deleted.status)
        assertTrue(client.servers().servers.isEmpty())
        assertEquals(
            HttpStatusCode.NotFound,
            client.delete("/mcp/servers/${created.id}") { bearer(BOOTSTRAP) }.status,
        )
        assertEquals(2, fixture.writes())
    }

    @Test
    fun `restart asks the agent to restart and reports the result`() = withApp { builder, fixture ->
        val response = builder.client.post("/mcp/restart") { bearer(BOOTSTRAP) }

        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals(1, fixture.gateway.restarts)
        assertTrue(JudeJson.decodeFromString<McpRestartResponse>(response.bodyAsText()).message.isNotBlank())
    }

    @Test
    fun `a failed restart is reported instead of pretending it worked`() = withApp { builder, fixture ->
        fixture.gateway.restartFailure = IllegalStateException("port still in use")
        val response = builder.client.post("/mcp/restart") { bearer(BOOTSTRAP) }

        assertEquals(HttpStatusCode.InternalServerError, response.status)
        assertTrue(JudeJson.decodeFromString<ErrorBody>(response.bodyAsText()).error.contains("port still in use"))
    }

    private companion object {
        const val BOOTSTRAP = "bootstrap-token"
    }
}
