package dev.jude.server

import dev.jude.contracts.JudeJson
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChatRouteTest {
    private class FakeGateway(private val turns: TurnRegistry) : OcGateway {
        var prompts = 0
        var interrupts = 0

        override suspend fun waitForTools(timeoutMs: Long) = true

        override suspend fun createSession(): String = "sess-1"

        override suspend fun prompt(sessionId: String, text: String, files: List<JsonObject>): OcResponse {
            prompts++
            turns.onEvent("session.text.delta", delta(sessionId, "Hello "))
            turns.onEvent("session.text.delta", delta(sessionId, "world"))
            turns.onEvent("session.execution.succeeded", buildJsonObject { put("sessionID", sessionId) })
            return OcResponse(true, 200, JsonObject(emptyMap()), "")
        }

        override suspend fun interrupt(sessionId: String): OcResponse {
            interrupts++
            return OcResponse(true, 200, JsonObject(emptyMap()), "")
        }

        override suspend fun sessionTitle(sessionId: String): String = "OpenCode title"

        private fun delta(sessionId: String, text: String) = buildJsonObject {
            put("sessionID", sessionId)
            put("delta", text)
        }
    }

    private fun testConfig(dir: Path) = ServerConfig(
        bind = "127.0.0.1",
        port = 0,
        token = "test-token",
        configFile = dir.resolve("config.json"),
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
    )

    private fun withApp(
        block: suspend (ApplicationTestBuilder, AppContext, FakeGateway, TurnRegistry) -> Unit,
    ) = runTest {
        val dir = Files.createTempDirectory("jude-chat-test")
        val database = Database.open(dir.resolve("state.db"))
        val readiness = Readiness().apply {
            opencode.set(true)
            events.set(true)
            tools.set(true)
        }
        val turns = TurnRegistry()
        val gateway = FakeGateway(turns)
        val attachments = Attachments(dir.resolve("attachments"), database)
        val config = testConfig(dir)
        val app = AppContext(
            config = config,
            database = database,
            readiness = readiness,
            device = DeviceChannel(),
            bridge = gateway,
            sessions = Sessions(database, gateway),
            turns = turns,
            attachments = attachments,
            soniox = SonioxKeys(config),
            limits = Limits(),
            scope = this,
        )
        try {
            testApplication {
                application { module(app) }
                block(this, app, gateway, turns)
            }
        } finally {
            database.close()
        }
    }

    private fun authorize(builder: io.ktor.client.request.HttpRequestBuilder) {
        builder.header(HttpHeaders.Authorization, "Bearer test-token")
        builder.contentType(ContentType.Application.Json)
    }

    @Test
    fun `turn streams start delta and done`() = withApp { builder, ctx, gateway, _ ->
        val response = builder.client.post("/chat") {
            authorize(this)
            setBody("""{"conversationId":"c1","text":"hi"}""")
        }
        assertEquals(HttpStatusCode.OK, response.status)
        val body = response.bodyAsText()
        assertTrue(body.contains("\"type\":\"start\""), body)
        assertTrue(body.contains("\"type\":\"delta\""), body)
        assertTrue(body.contains("\"type\":\"done\""), body)
        assertTrue(body.contains("Hello world"), body)
        assertEquals(1, gateway.prompts)
        assertEquals("sess-1", ctx.database.sessionId("c1"))
    }

    @Test
    fun `a second turn for the same conversation is refused`() = withApp { builder, _, gateway, turns ->
        turns.register(Turn("busy", "other") { })
        val response = builder.client.post("/chat") {
            authorize(this)
            setBody("""{"conversationId":"busy","text":"hi"}""")
        }
        assertEquals(HttpStatusCode.Conflict, response.status)
        assertEquals(0, gateway.prompts)
    }

    @Test
    fun `cancel interrupts the running turn`() = withApp { builder, _, gateway, turns ->
        val turn = Turn("live", "s9") { }
        turns.register(turn)
        val response = builder.client.post("/chat/cancel") {
            authorize(this)
            setBody("""{"conversationId":"live"}""")
        }
        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals(1, gateway.interrupts)
        assertTrue(turn.finished)
    }

    @Test
    fun `cancel without a turn is a 404`() = withApp { builder, _, _, _ ->
        val response = builder.client.post("/chat/cancel") {
            authorize(this)
            setBody("""{"conversationId":"none"}""")
        }
        assertEquals(HttpStatusCode.NotFound, response.status)
    }

    @Test
    fun `snapshot push stores the newest and ignores an older one`() = withApp { builder, _, _, _ ->
        val newer = builder.client.putSnapshot("c1", 2_000, "newest")
        assertEquals("true", newer["applied"]!!.jsonPrimitive.content)

        val older = builder.client.putSnapshot("c1", 1_000, "older")
        assertEquals("false", older["applied"]!!.jsonPrimitive.content)

        val list = builder.client.getConversations()["conversations"]!!.jsonArray
        assertEquals(1, list.size)
        assertEquals(2_000L, list[0].jsonObject["updatedAt"]!!.jsonPrimitive.content.toLong())
    }

    @Test
    fun `health reports readiness without auth`() = withApp { builder, _, _, _ ->        val response = builder.client.get("/health")
        assertEquals(HttpStatusCode.OK, response.status)
        val health = JudeJson.decodeFromString<JsonObject>(response.bodyAsText())
        assertEquals("true", health["ok"]!!.jsonPrimitive.content)
        assertEquals("true", health["tools"]!!.jsonPrimitive.content)
    }

    @Test
    fun `conversation title prefers the OpenCode session`() = withApp { builder, _, _, _ ->
        builder.client.post("/chat") {
            authorize(this)
            setBody("""{"conversationId":"c1","text":"hi"}""")
        }
        val list = builder.client.getConversations()["conversations"]!!.jsonArray
        assertEquals("OpenCode title", list[0].jsonObject["title"]!!.jsonPrimitive.content)
    }

    private suspend fun HttpClient.putSnapshot(id: String, updatedAt: Long, title: String): JsonObject {
        val response = put("/conversations/$id") {
            authorize(this)
            setBody("""{"title":"$title","updatedAt":$updatedAt,"messages":[]}""")
        }
        return JudeJson.decodeFromString(response.bodyAsText())
    }

    private suspend fun HttpClient.getConversations(): JsonObject {
        val response = get("/conversations") {
            header(HttpHeaders.Authorization, "Bearer test-token")
        }
        return JudeJson.decodeFromString(response.bodyAsText())
    }
}
