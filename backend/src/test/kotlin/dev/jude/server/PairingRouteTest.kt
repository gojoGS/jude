package dev.jude.server

import dev.jude.contracts.DeviceTokenResponse
import dev.jude.contracts.JudeJson
import dev.jude.contracts.ModelOption
import dev.jude.contracts.ModelSelection
import dev.jude.contracts.PairCodeResponse
import dev.jude.contracts.PairResponse
import dev.jude.contracts.UsageStats
import io.ktor.client.HttpClient
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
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
import kotlin.test.assertNotEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PairingRouteTest {

    private class NoopGateway : OcGateway {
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
    }

    private fun testConfig(dir: Path, token: String = BOOTSTRAP) = ServerConfig(
        bind = "127.0.0.1",
        port = 0,
        token = token,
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

    private fun withApp(block: suspend (ApplicationTestBuilder, AppContext) -> Unit) = runTest {
        val dir = Files.createTempDirectory("jude-pairing-route")
        val database = Database.open(dir.resolve("state.db"))
        val config = testConfig(dir)
        val devices = Devices(database)
        val app = AppContext(
            config = config,
            database = database,
            devices = devices,
            pairing = PairingCodes(config.pairingFile),
            readiness = Readiness().apply {
                opencode.set(true)
                events.set(true)
                tools.set(true)
            },
            device = DeviceChannel(),
            bridge = NoopGateway(),
            sessions = Sessions(database, NoopGateway()),
            turns = TurnRegistry(),
            attachments = Attachments(dir.resolve("attachments"), database),
            soniox = SonioxKeys(config),
            limits = Limits(),
            settings = AssistantSettingsService(config, NoopGateway(), dir.resolve("settings.json")),
            scope = this,
        )
        try {
            testApplication {
                application { module(app) }
                block(this, app)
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

    private suspend fun HttpClient.createDevice(token: String, name: String): DeviceTokenResponse {
        val response = post("/devices") {
            bearer(token)
            json()
            setBody("""{"name":"$name"}""")
        }
        assertEquals(HttpStatusCode.Created, response.status)
        return JudeJson.decodeFromString(response.bodyAsText())
    }

    private suspend fun HttpClient.pairCode(token: String): PairCodeResponse {
        val response = post("/pair/code") {
            bearer(token)
            json()
            setBody("{}")
        }
        assertEquals(HttpStatusCode.OK, response.status)
        return JudeJson.decodeFromString(response.bodyAsText())
    }

    private suspend fun HttpClient.pair(code: String, name: String): HttpResponse = post("/pair") {
        json()
        setBody("""{"code":"$code","deviceName":"$name"}""")
    }

    private suspend fun HttpClient.getConversations(token: String? = null): HttpResponse = get("/conversations") {
        token?.let { bearer(it) }
    }

    @Test
    fun `only health and pairing are unauthenticated`() = withApp { builder, _ ->
        assertEquals(HttpStatusCode.OK, builder.client.get("/health").status)
        assertEquals(HttpStatusCode.Unauthorized, builder.client.getConversations().status)
        assertEquals(
            HttpStatusCode.Unauthorized,
            builder.client.post("/devices") { json(); setBody("{}") }.status,
        )
        assertEquals(
            HttpStatusCode.Unauthorized,
            builder.client.post("/pair/code") { json(); setBody("{}") }.status,
        )
    }

    @Test
    fun `bootstrap creates lists and revokes, and the device token works meanwhile`() = withApp { builder, _ ->
        val device = builder.client.createDevice(BOOTSTRAP, "Pixel")

        val list = builder.client.get("/devices") { bearer(BOOTSTRAP) }
        assertEquals(HttpStatusCode.OK, list.status)
        val body = list.bodyAsText()
        assertTrue(body.contains("Pixel"), body)
        assertFalse(body.contains("token"), body)
        assertFalse(body.contains(device.token), body)

        assertEquals(HttpStatusCode.OK, builder.client.getConversations(device.token).status)

        // A live phone may read the list for Settings → Devices, and the list never carries a token.
        val byDevice = builder.client.get("/devices") { bearer(device.token) }
        assertEquals(HttpStatusCode.OK, byDevice.status)
        val deviceBody = byDevice.bodyAsText()
        assertTrue(deviceBody.contains("Pixel"), deviceBody)
        assertFalse(deviceBody.contains(device.token), deviceBody)
        assertFalse(deviceBody.contains("token"), deviceBody)

        // Admin routes stay bootstrap-only even for a live device token.
        assertEquals(
            HttpStatusCode.Forbidden,
            builder.client.deleteDevice(device.deviceId, device.token).status,
        )
        assertEquals(
            HttpStatusCode.Forbidden,
            builder.client.post("/pair/code") {
                bearer(device.token)
                json()
                setBody("{}")
            }.status,
        )

        val deleted = builder.client.deleteDevice(device.deviceId, BOOTSTRAP)
        assertEquals(HttpStatusCode.OK, deleted.status)
        assertEquals(HttpStatusCode.Unauthorized, builder.client.getConversations(device.token).status)
    }

    private suspend fun HttpClient.deleteDevice(id: String, token: String): HttpResponse =
        delete("/devices/$id") { bearer(token) }

    @Test
    fun `a device may rotate only its own token, bootstrap may rotate any`() = withApp { builder, _ ->
        val first = builder.client.createDevice(BOOTSTRAP, "Pixel")
        val second = builder.client.createDevice(BOOTSTRAP, "Tablet")

        val rotated = builder.client.post("/devices/${first.deviceId}/rotate") {
            bearer(first.token)
            json()
            setBody("{}")
        }
        assertEquals(HttpStatusCode.OK, rotated.status)
        val renewed = JudeJson.decodeFromString<DeviceTokenResponse>(rotated.bodyAsText())
        assertNotEquals(first.token, renewed.token)

        assertEquals(HttpStatusCode.Unauthorized, builder.client.getConversations(first.token).status)
        assertEquals(HttpStatusCode.OK, builder.client.getConversations(renewed.token).status)

        val foreign = builder.client.post("/devices/${second.deviceId}/rotate") {
            bearer(renewed.token)
            json()
            setBody("{}")
        }
        assertEquals(HttpStatusCode.Forbidden, foreign.status)

        val byBootstrap = builder.client.post("/devices/${second.deviceId}/rotate") {
            bearer(BOOTSTRAP)
            json()
            setBody("{}")
        }
        assertEquals(HttpStatusCode.OK, byBootstrap.status)
    }

    @Test
    fun `a pairing code creates a device once and errors uniformly`() = withApp { builder, _ ->
        val issued = builder.client.pairCode(BOOTSTRAP)
        assertEquals(8, issued.code.length)

        val paired = builder.client.pair(issued.code, "Pixel")
        assertEquals(HttpStatusCode.OK, paired.status)
        val response = JudeJson.decodeFromString<PairResponse>(paired.bodyAsText())
        assertNotNull(response.deviceId)
        assertTrue(response.token.length >= 64)
        assertEquals("Jude", response.serverName)
        assertEquals(HttpStatusCode.OK, builder.client.getConversations(response.token).status)

        val reused = builder.client.pair(issued.code, "Tablet")
        assertEquals(HttpStatusCode.BadRequest, reused.status)
        val reusedBody = reused.bodyAsText()

        val unknown = builder.client.pair("ZZZZZZZZ", "Phone that does not exist")
        assertEquals(HttpStatusCode.BadRequest, unknown.status)
        assertEquals(reusedBody, unknown.bodyAsText(), "pair errors must not reveal which part failed")
        assertTrue(reusedBody.contains("pairing code is invalid or expired"), reusedBody)

        val malformed = builder.client.post("/pair") {
            json()
            setBody("not json")
        }
        assertEquals(HttpStatusCode.BadRequest, malformed.status)
        assertEquals(reusedBody, malformed.bodyAsText())
    }

    @Test
    fun `pairing attempts are rate limited per address`() = withApp { builder, _ ->
        repeat(5) {
            assertEquals(HttpStatusCode.BadRequest, builder.client.pair("ZZZZZZZZ", "x").status)
        }
        val limited = builder.client.pair("ZZZZZZZZ", "x")
        assertEquals(HttpStatusCode.TooManyRequests, limited.status)
        assertTrue(limited.bodyAsText().contains("pairing code is invalid or expired"))
    }

    private companion object {
        const val BOOTSTRAP = "bootstrap-token"
    }
}
