package dev.jude.server

import dev.jude.contracts.AutomationHook
import dev.jude.contracts.AutomationLimits
import dev.jude.contracts.DeviceResult
import dev.jude.contracts.ModelOption
import dev.jude.contracts.ModelSelection
import dev.jude.contracts.UsageStats
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * `POST /automations/hooks`. The phone is the source of truth for which ids exist, so the route
 * forwards the call over the device stream and turns the answer into a status code.
 */
class AutomationHookRouteTest {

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

    private fun withApp(block: suspend (ApplicationTestBuilder, AppContext) -> Unit) = runTest {
        val dir = Files.createTempDirectory("jude-hook-route")
        val database = Database.open(dir.resolve("state.db"))
        val config = testConfig(dir)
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

    private fun io.ktor.client.request.HttpRequestBuilder.authorize() {
        header(HttpHeaders.Authorization, "Bearer $BOOTSTRAP")
        contentType(ContentType.Application.Json)
    }

    private fun body(id: Long, text: String = ""): String = """{"id":$id,"text":"$text"}"""

    /** Reads the forwarded call and answers it as the phone would. */
    private suspend fun DeviceConnection.answer(
        app: AppContext,
        ok: Boolean,
        code: String,
        status: String,
    ) {
        val frame = withTimeout(5_000) { frames.receive() } as DeviceFrame.Payload
        val wire = Json.parseToJsonElement(frame.json).jsonObject
        assertEquals(AutomationHook.TOOL, wire["tool"]?.jsonPrimitive?.content)
        assertEquals(42L, wire["args"]?.jsonObject?.get("id")?.jsonPrimitive?.long)
        val callId = wire["callId"]?.jsonPrimitive?.content ?: error("missing callId")
        val data = buildJsonObject {
            put("accepted", ok)
            put("code", code)
            put("status", status)
            put("message", "from the phone")
        }
        assertTrue(app.device.complete(DEVICE, DeviceResult(callId = callId, ok = ok, data = data)))
    }

    @Test
    fun `the route requires the bearer token`() = withApp { builder, _ ->
        val response = builder.client.post("/automations/hooks") {
            contentType(ContentType.Application.Json)
            setBody("""{"id":42}""")
        }
        assertEquals(HttpStatusCode.Unauthorized, response.status)
    }

    @Test
    fun `an offline phone is a conflict`() = withApp { builder, _ ->
        val response = builder.client.post("/automations/hooks") {
            authorize()
            setBody(body(42))
        }
        assertEquals(HttpStatusCode.Conflict, response.status)
        assertTrue(response.bodyAsText().contains("not connected"))
    }

    @Test
    fun `an unknown id is a 404 from the phone`() = withApp { builder, app ->
        coroutineScope {
            val connection = app.device.attach(DEVICE)
            val request = async {
                builder.client.post("/automations/hooks") {
                    authorize()
                    setBody(body(42, "Build 7 failed"))
                }
            }
            connection.answer(app, ok = false, code = AutomationHook.UNKNOWN, status = "")
            val response = request.await()
            // StatusPages owns every 404 body, so only the status is this route's own signal.
            assertEquals(HttpStatusCode.NotFound, response.status)
        }
    }

    @Test
    fun `an accepted hook is a 202 with the row status`() = withApp { builder, app ->
        coroutineScope {
            val connection = app.device.attach(DEVICE)
            val request = async {
                builder.client.post("/automations/hooks") {
                    authorize()
                    setBody(body(42, "Build 7 failed"))
                }
            }
            connection.answer(app, ok = true, code = AutomationHook.ACCEPTED, status = "Ran")
            val response = request.await()
            assertEquals(HttpStatusCode.Accepted, response.status)
            val text = response.bodyAsText()
            assertTrue(text.contains("\"automationId\":42"), text)
            assertTrue(text.contains("\"status\":\"Ran\""), text)
        }
    }

    @Test
    fun `a bad id is rejected before any forwarding`() = withApp { builder, _ ->
        val response = builder.client.post("/automations/hooks") {
            authorize()
            setBody("""{"id":0}""")
        }
        assertEquals(HttpStatusCode.BadRequest, response.status)
    }

    @Test
    fun `text over the cap is refused before any forwarding`() = withApp { builder, app ->
        app.device.attach(DEVICE)
        val response = builder.client.post("/automations/hooks") {
            authorize()
            setBody(body(42, "x".repeat(AutomationLimits.HOOK_TEXT_MAX + 1)))
        }
        assertEquals(HttpStatusCode.PayloadTooLarge, response.status)
    }

    @Test
    fun `two connected phones leave a bootstrap hook ambiguous`() = withApp { builder, app ->
        app.device.attach(DEVICE)
        app.device.attach("phone-2")
        val response = builder.client.post("/automations/hooks") {
            authorize()
            setBody(body(42))
        }
        assertEquals(HttpStatusCode.Conflict, response.status)
        assertTrue(response.bodyAsText().contains("more than one"), response.bodyAsText())
    }

    private companion object {
        const val BOOTSTRAP = "bootstrap-token"
        const val DEVICE = "phone-1"
    }
}
