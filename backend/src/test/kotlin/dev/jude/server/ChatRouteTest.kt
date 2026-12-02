package dev.jude.server

import dev.jude.contracts.JudeJson
import dev.jude.contracts.ModelOption
import dev.jude.contracts.ModelSelection
import dev.jude.contracts.UsageStats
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
        var sessions = 0
        var switchCalls = 0
        var usageResult: UsageStats? = null
        val deadSessions = mutableSetOf<String>()
        val prompt404Once = mutableSetOf<String>()
        var modelList: List<ModelOption>? = listOf(
            ModelOption("opencode-go", "deepseek-v4.1-flash", "DeepSeek V4.1 Flash"),
        )
        var agentDetails: AgentDetails? = AgentDetails(
            model = ModelSelection("opencode-go", "deepseek-v4.1-flash"),
            steps = 6,
        )
        val promptTexts = mutableListOf<String>()
        val turnDevices = mutableListOf<String?>()

        override suspend fun waitForTools(timeoutMs: Long) = true

        override suspend fun createSession(): String = "sess-${++sessions}"

        override suspend fun sessionAlive(sessionId: String): Boolean = sessionId !in deadSessions

        override suspend fun models(): List<ModelOption>? = modelList

        override suspend fun agent(name: String): AgentDetails? = agentDetails

        override suspend fun switchModel(sessionId: String, model: ModelSelection): Boolean {
            switchCalls++
            return true
        }

        override suspend fun usage(sessionId: String, sinceMs: Long): UsageStats? = usageResult

        override suspend fun prompt(sessionId: String, text: String, files: List<JsonObject>): OcResponse {
            prompts++
            promptTexts += text
            turnDevices += turns.soleTurn()?.deviceId
            if (prompt404Once.remove(sessionId)) {
                return OcResponse(false, 404, JsonObject(emptyMap()), "session not found")
            }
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
        Files.writeString(
            dir.resolve("opencode.json"),
            """{"agents":{"jude":{"description":"test","steps":6}}}""",
        )
        val app = AppContext(
            config = config,
            database = database,
            devices = Devices(database),
            pairing = PairingCodes(dir.resolve("pairing.txt")),
            readiness = readiness,
            device = DeviceChannel(),
            bridge = gateway,
            sessions = Sessions(database, gateway),
            turns = turns,
            attachments = attachments,
            soniox = SonioxKeys(config),
            limits = Limits(),
            settings = AssistantSettingsService(config, gateway, dir.resolve("settings.json")),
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
    fun `reply language is pinned in the prompt`() = withApp { builder, _, gateway, _ ->
        val response = builder.client.post("/chat") {
            authorize(this)
            setBody("""{"conversationId":"c1","text":"check my mail","language":"en"}""")
        }
        assertEquals(HttpStatusCode.OK, response.status)
        val sent = gateway.promptTexts.single()
        assertTrue(sent.startsWith("[Language: reply in English."), sent)
        assertTrue(sent.endsWith("check my mail"), sent)
    }

    @Test
    fun `hungarian turn pins hungarian`() = withApp { builder, _, gateway, _ ->
        val response = builder.client.post("/chat") {
            authorize(this)
            setBody("""{"conversationId":"c1","text":"nézd meg a leveleimet","language":"hu"}""")
        }
        assertEquals(HttpStatusCode.OK, response.status)
        val sent = gateway.promptTexts.single()
        assertTrue(sent.startsWith("[Language: reply in Hungarian."), sent)
    }

    @Test
    fun `memory block sits between the language directive and the user text`() = withApp { builder, ctx, gateway, _ ->
        ctx.database.rememberMemory("timezone", "Europe/Budapest")
        ctx.database.rememberMemory("coffee", "black, no sugar")

        val response = builder.client.post("/chat") {
            authorize(this)
            setBody("""{"conversationId":"c1","text":"what time is it","language":"en"}""")
        }
        assertEquals(HttpStatusCode.OK, response.status)

        val sent = gateway.promptTexts.single()
        assertTrue(sent.startsWith("[Language: reply in English."), sent)
        assertTrue(sent.endsWith("what time is it"), sent)
        assertTrue(sent.contains("Long-term memory"), sent)
        assertTrue(sent.contains("coffee: black, no sugar"), sent)
        assertTrue(sent.contains("timezone: Europe/Budapest"), sent)
        assertTrue(sent.indexOf("Long-term memory") < sent.indexOf("what time is it"), sent)
        assertTrue(sent.indexOf("coffee:") < sent.indexOf("timezone:"), sent)
    }

    @Test
    fun `language, turn context, memory, and standing instructions precede the user text`() = withApp {
        builder, ctx, gateway, _ ->
        val saved = builder.client.put("/assistant/instructions") {
            authorize(this)
            setBody("""{"instructions":"Call me Barth.\nKeep replies short."}""")
        }
        assertEquals(HttpStatusCode.OK, saved.status)
        ctx.database.rememberMemory("city", "Budapest")

        val epoch = java.time.Instant.parse("2026-11-26T13:05:00Z").toEpochMilli()
        val start = java.time.Instant.parse("2026-11-26T15:00:00Z").toEpochMilli()
        val end = java.time.Instant.parse("2026-11-26T15:45:00Z").toEpochMilli()
        val response = builder.client.post("/chat") {
            authorize(this)
            setBody(
                """{"conversationId":"c1","text":"what is next","language":"en",""" +
                    """"context":{"epochMillis":$epoch,"timeZoneId":"Europe/Budapest",""" +
                    """"batteryPercent":82,"charging":true,""" +
                    """"nextEvent":{"title":"Dentist","startMillis":$start,"endMillis":$end}}}""",
            )
        }
        assertEquals(HttpStatusCode.OK, response.status)

        val sent = gateway.promptTexts.single()
        assertTrue(sent.indexOf("[Language: reply in English.") < sent.indexOf("Current context"), sent)
        assertTrue(sent.indexOf("Current context") < sent.indexOf("Long-term memory"), sent)
        assertTrue(sent.indexOf("Long-term memory") < sent.indexOf("Standing instructions"), sent)
        assertTrue(sent.indexOf("Standing instructions") < sent.indexOf("what is next"), sent)
        assertTrue(sent.contains("Call me Barth. Keep replies short."), sent)
        assertTrue(sent.contains("Next event: Dentist today 16:00-16:45."), sent)
    }

    @Test
    fun `clearing instructions removes the block from the next prompt`() = withApp {
        builder, _, gateway, _ ->
        builder.client.put("/assistant/instructions") {
            authorize(this)
            setBody("""{"instructions":"Call me Barth."}""")
        }
        builder.client.put("/assistant/instructions") {
            authorize(this)
            setBody("""{"instructions":""}""")
        }

        builder.client.post("/chat") {
            authorize(this)
            setBody("""{"conversationId":"c1","text":"hi"}""")
        }

        assertEquals("hi", gateway.promptTexts.single())
    }

    @Test
    fun `instructions over the cap are a bad request`() = withApp { builder, _, _, _ ->
        val response = builder.client.put("/assistant/instructions") {
            authorize(this)
            setBody("""{"instructions":"${"x".repeat(2_001)}"}""")
        }

        assertEquals(HttpStatusCode.BadRequest, response.status)
        assertTrue(response.bodyAsText().contains("2000"), response.bodyAsText())
    }

    @Test
    fun `no memories adds no block to the prompt`() = withApp { builder, _, gateway, _ ->
        val response = builder.client.post("/chat") {
            authorize(this)
            setBody("""{"conversationId":"c1","text":"hi","language":"hu"}""")
        }
        assertEquals(HttpStatusCode.OK, response.status)

        val sent = gateway.promptTexts.single()
        assertTrue(!sent.contains("Long-term memory"), sent)
        assertEquals(replyLanguageDirective("hu") + " hi", sent)
    }

    @Test
    fun `notes and lists are not injected into the prompt`() = withApp { builder, ctx, gateway, _ ->
        ctx.database.saveNote("wifi", "the code is on the router")
        ctx.database.addListItem("shopping list", "milk")

        val response = builder.client.post("/chat") {
            authorize(this)
            setBody("""{"conversationId":"c1","text":"hi","language":"hu"}""")
        }
        assertEquals(HttpStatusCode.OK, response.status)

        val sent = gateway.promptTexts.single()
        assertEquals(replyLanguageDirective("hu") + " hi", sent)
        assertTrue(!sent.contains("shopping list"), sent)
        assertTrue(!sent.contains("wifi"), sent)
    }

    @Test
    fun `missing language leaves the prompt untouched`() = withApp { builder, _, gateway, _ ->
        val response = builder.client.post("/chat") {
            authorize(this)
            setBody("""{"conversationId":"c1","text":"hi"}""")
        }
        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals("hi", gateway.promptTexts.single())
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
    fun `a turn in another conversation is refused while one is running`() = withApp {
        builder, _, gateway, turns ->
        turns.register(Turn("busy", "other") { })
        val response = builder.client.post("/chat") {
            authorize(this)
            setBody("""{"conversationId":"different","text":"hi"}""")
        }
        assertEquals(HttpStatusCode.Conflict, response.status)
        assertEquals(0, gateway.prompts)
    }

    @Test
    fun `a turn records the device that sent the message`() = withApp { builder, ctx, gateway, _ ->
        val issued = ctx.devices.create("phone")
        val response = builder.client.post("/chat") {
            header(HttpHeaders.Authorization, "Bearer ${issued.token}")
            contentType(ContentType.Application.Json)
            setBody("""{"conversationId":"c1","text":"hi"}""")
        }
        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals(issued.deviceId, gateway.turnDevices.single())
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
    fun `an empty conversation snapshot starts a fresh session`() = withApp { builder, ctx, _, _ ->
        builder.client.post("/chat") {
            authorize(this)
            setBody("""{"conversationId":"c1","text":"hi"}""")
        }
        assertEquals("sess-1", ctx.database.sessionId("c1"))

        // The phone pushes a brand-new conversation with no messages; the id must not keep its
        // old session even when it was used before (reinstall, restored backup).
        builder.client.putSnapshot("c1", 5_000, "New conversation")

        builder.client.post("/chat") {
            authorize(this)
            setBody("""{"conversationId":"c1","text":"fresh start"}""")
        }
        assertEquals("sess-2", ctx.database.sessionId("c1"))
    }

    @Test
    fun `a repeated conversation keeps its session`() = withApp { builder, ctx, _, _ ->
        builder.client.post("/chat") {
            authorize(this)
            setBody("""{"conversationId":"c1","text":"hi"}""")
        }
        builder.client.putSnapshot("c1", 5_000, "continued", """[{"fromUser":true,"text":"hi"}]""")

        builder.client.post("/chat") {
            authorize(this)
            setBody("""{"conversationId":"c1","text":"again"}""")
        }
        assertEquals("sess-1", ctx.database.sessionId("c1"))
    }

    @Test
    fun `a dead stored session is replaced and the turn still succeeds`() = withApp { builder, ctx, gateway, _ ->
        ctx.database.setSession("c1", "gone")
        gateway.deadSessions += "gone"

        val response = builder.client.post("/chat") {
            authorize(this)
            setBody("""{"conversationId":"c1","text":"hi"}""")
        }

        assertEquals(HttpStatusCode.OK, response.status)
        val body = response.bodyAsText()
        assertTrue(body.contains("\"type\":\"notice\""), body)
        assertTrue(body.contains("Session reset"), body)
        assertTrue(body.contains("\"type\":\"done\""), body)
        assertEquals("sess-1", ctx.database.sessionId("c1"))
        assertEquals(1, gateway.prompts)
    }

    @Test
    fun `a prompt 404 recreates the session once and retries`() = withApp { builder, ctx, gateway, _ ->
        gateway.prompt404Once += "sess-1"

        val response = builder.client.post("/chat") {
            authorize(this)
            setBody("""{"conversationId":"c1","text":"hi"}""")
        }

        assertEquals(HttpStatusCode.OK, response.status)
        val body = response.bodyAsText()
        assertTrue(body.contains("\"type\":\"notice\""), body)
        assertTrue(body.contains("\"type\":\"done\""), body)
        assertEquals("sess-2", ctx.database.sessionId("c1"))
        assertEquals(2, gateway.prompts)
    }

    @Test
    fun `health reports readiness without auth`() = withApp { builder, _, _, _ ->        val response = builder.client.get("/health")
        assertEquals(HttpStatusCode.OK, response.status)
        val health = JudeJson.decodeFromString<JsonObject>(response.bodyAsText())
        assertEquals("true", health["ok"]!!.jsonPrimitive.content)
        assertEquals("true", health["tools"]!!.jsonPrimitive.content)
    }

    @Test
    fun `usage is emitted before done and accumulated on the conversation`() = withApp {
        builder, _, gateway, _ ->
        gateway.usageResult = UsageStats(
            costUsd = 0.0031,
            inputTokens = 12_000,
            outputTokens = 340,
            cachedInputTokens = 1_000,
        )

        val first = builder.client.post("/chat") {
            authorize(this)
            setBody("""{"conversationId":"c1","text":"hi"}""")
        }.bodyAsText()
        assertTrue(first.contains("\"type\":\"usage\""), first)
        assertTrue(first.indexOf("\"type\":\"usage\"") < first.indexOf("\"type\":\"done\""), first)
        assertTrue(first.contains("\"costUsd\":0.0031"), first)
        assertTrue(first.contains("\"inputTokens\":12000"), first)

        val conversation = builder.client.getConversations()["conversations"]!!.jsonArray[0].jsonObject
        assertEquals(0.0031, conversation["costUsd"]!!.jsonPrimitive.content.toDouble(), 1e-9)
        assertEquals(12_000, conversation["inputTokens"]!!.jsonPrimitive.content.toLong())
        assertEquals(340, conversation["outputTokens"]!!.jsonPrimitive.content.toLong())
        assertEquals(1_000, conversation["cachedInputTokens"]!!.jsonPrimitive.content.toLong())

        builder.client.post("/chat") {
            authorize(this)
            setBody("""{"conversationId":"c1","text":"again"}""")
        }

        val accumulated = builder.client.getConversations()["conversations"]!!.jsonArray[0].jsonObject
        assertEquals(0.0062, accumulated["costUsd"]!!.jsonPrimitive.content.toDouble(), 1e-9)
        assertEquals(24_000, accumulated["inputTokens"]!!.jsonPrimitive.content.toLong())
    }

    @Test
    fun `a successful turn without usage keeps the old wire shape`() = withApp { builder, _, _, _ ->
        val body = builder.client.post("/chat") {
            authorize(this)
            setBody("""{"conversationId":"c1","text":"hi"}""")
        }.bodyAsText()

        assertTrue(!body.contains("\"type\":\"usage\""), body)
        assertTrue(body.contains("\"type\":\"done\""), body)
    }

    @Test
    fun `saved model is applied before the prompt`() = withApp { builder, _, gateway, _ ->
        val saved = builder.client.put("/assistant/model") {
            authorize(this)
            setBody("""{"model":{"providerID":"opencode-go","id":"deepseek-v4.1-flash"}}""")
        }
        assertEquals(HttpStatusCode.OK, saved.status)

        builder.client.post("/chat") {
            authorize(this)
            setBody("""{"conversationId":"c1","text":"hi"}""")
        }

        assertEquals(1, gateway.switchCalls)
    }

    @Test
    fun `an unknown model is rejected with a clear error`() = withApp { builder, _, _, _ ->
        val response = builder.client.put("/assistant/model") {
            authorize(this)
            setBody("""{"model":{"providerID":"opencode-go","id":"not-a-model"}}""")
        }

        assertEquals(HttpStatusCode.BadRequest, response.status)
        assertTrue(response.bodyAsText().contains("unknown model"), response.bodyAsText())
    }

    @Test
    fun `settings expose the agent default until a model is saved`() = withApp { builder, _, _, _ ->
        val before = builder.client.get("/assistant/settings") {
            header(HttpHeaders.Authorization, "Bearer test-token")
        }
        assertEquals(HttpStatusCode.OK, before.status)
        val beforeJson = JudeJson.decodeFromString<JsonObject>(before.bodyAsText())
        assertEquals(
            "opencode-go",
            beforeJson["effectiveModel"]!!.jsonObject["providerID"]!!.jsonPrimitive.content,
        )
        assertEquals(6, beforeJson["steps"]!!.jsonPrimitive.content.toInt())
        assertEquals(1, beforeJson["models"]!!.jsonArray.size)
    }

    @Test
    fun `step limit is validated and written to the workspace config`() = withApp { builder, _, _, _ ->
        val rejected = builder.client.put("/assistant/steps") {
            authorize(this)
            setBody("""{"steps":51}""")
        }
        assertEquals(HttpStatusCode.BadRequest, rejected.status)

        val accepted = builder.client.put("/assistant/steps") {
            authorize(this)
            setBody("""{"steps":9}""")
        }
        assertEquals(HttpStatusCode.OK, accepted.status)
        assertTrue(accepted.bodyAsText().contains("\"steps\":9"), accepted.bodyAsText())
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

    private suspend fun HttpClient.putSnapshot(
        id: String,
        updatedAt: Long,
        title: String,
        messages: String = "[]",
    ): JsonObject {
        val response = put("/conversations/$id") {
            authorize(this)
            setBody("""{"title":"$title","updatedAt":$updatedAt,"messages":$messages}""")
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
