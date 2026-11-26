package dev.jude.server

import dev.jude.contracts.DeviceTokenResponse
import dev.jude.contracts.ErrorBody
import dev.jude.contracts.JudeJson
import dev.jude.contracts.ListItemDto
import dev.jude.contracts.ListsResponse
import dev.jude.contracts.MemoriesResponse
import dev.jude.contracts.MemoryDto
import dev.jude.contracts.MemorySuggestionsResponse
import dev.jude.contracts.ModelOption
import dev.jude.contracts.ModelSelection
import dev.jude.contracts.NoteDto
import dev.jude.contracts.NotesResponse
import dev.jude.contracts.UsageStats
import io.ktor.client.HttpClient
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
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
import kotlin.test.assertIs
import kotlin.test.assertTrue

class KnowledgeRoutesTest {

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
        val dir = Files.createTempDirectory("jude-knowledge-route")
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
            memory = MemoryService(database),
            notes = NotesService(database),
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

    private suspend fun HttpClient.device(name: String): DeviceTokenResponse {
        val response = post("/devices") {
            bearer(BOOTSTRAP)
            json()
            setBody("""{"name":"$name"}""")
        }
        assertEquals(HttpStatusCode.Created, response.status)
        return JudeJson.decodeFromString(response.bodyAsText())
    }

    private suspend fun HttpClient.getJson(path: String, token: String): HttpResponse =
        get(path) { bearer(token) }

    private suspend fun HttpClient.postJson(path: String, token: String, body: String): HttpResponse =
        post(path) {
            bearer(token)
            json()
            setBody(body)
        }

    private suspend fun HttpClient.putJson(path: String, token: String, body: String): HttpResponse =
        put(path) {
            bearer(token)
            json()
            setBody(body)
        }

    @Test
    fun `knowledge routes require a paired token`() = withApp { builder, _ ->
        for (path in listOf("/memories", "/memories/suggestions", "/notes", "/lists")) {
            assertEquals(HttpStatusCode.Unauthorized, builder.client.get(path).status)
        }
        assertEquals(
            HttpStatusCode.Unauthorized,
            builder.client.putJson("/memories/city", "", """{"value":"x"}""").status,
        )
        assertEquals(
            HttpStatusCode.Unauthorized,
            builder.client.postJson("/notes", "", """{"title":"t","body":"b"}""").status,
        )

        // A paired device token is enough; these routes are not bootstrap-only.
        val device = builder.client.device("Pixel")
        assertEquals(HttpStatusCode.OK, builder.client.getJson("/memories", device.token).status)
        assertEquals(HttpStatusCode.OK, builder.client.getJson("/memories/suggestions", device.token).status)
        assertEquals(HttpStatusCode.OK, builder.client.getJson("/notes", device.token).status)
        assertEquals(HttpStatusCode.OK, builder.client.getJson("/lists", device.token).status)
    }

    @Test
    fun `memory suggestions list accept edit and dismiss`() = withApp { builder, app ->
        val device = builder.client.device("Pixel")
        val birthday = app.suggest("sister's birthday", "May 3")
        val coffee = app.suggest("coffee order", "flat white")

        val listed = builder.client.getJson("/memories/suggestions", device.token)
        assertEquals(HttpStatusCode.OK, listed.status)
        val suggestions = JudeJson.decodeFromString<MemorySuggestionsResponse>(listed.bodyAsText()).suggestions
        assertEquals(setOf("sister's birthday", "coffee order"), suggestions.map { it.key }.toSet())
        assertEquals("May 3", suggestions.single { it.key == "sister's birthday" }.value)
        assertTrue(suggestions.single { it.key == "sister's birthday" }.createdAt.isNotBlank())

        // Nothing is stored until the user accepts it.
        assertTrue(app.memory.all().isEmpty())

        val accepted = builder.client.postJson(
            "/memories/suggestions/${birthday.id}/accept",
            device.token,
            "{}",
        )
        assertEquals(HttpStatusCode.OK, accepted.status)
        assertEquals("May 3", JudeJson.decodeFromString<MemoryDto>(accepted.bodyAsText()).value)
        assertEquals("May 3", app.memory.all().single().value)

        val edited = builder.client.postJson(
            "/memories/suggestions/${coffee.id}/accept",
            device.token,
            """{"value":"cortado"}""",
        )
        assertEquals(HttpStatusCode.OK, edited.status)
        assertEquals("cortado", app.memory.all().single { it.key == "coffee order" }.value)
        assertTrue(app.memory.suggestions().isEmpty())

        assertEquals(
            HttpStatusCode.NotFound,
            builder.client.postJson("/memories/suggestions/${birthday.id}/accept", device.token, "{}").status,
        )
        assertEquals(
            HttpStatusCode.BadRequest,
            builder.client.postJson("/memories/suggestions/not-a-number/accept", device.token, "{}").status,
        )

        val dismissed = app.suggest("landlord", "call on Thursday")
        assertEquals(
            HttpStatusCode.OK,
            builder.client.delete("/memories/suggestions/${dismissed.id}") { bearer(device.token) }.status,
        )
        val afterDismiss = builder.client.getJson("/memories/suggestions", device.token)
        assertEquals(HttpStatusCode.OK, afterDismiss.status)
        assertTrue(
            JudeJson.decodeFromString<MemorySuggestionsResponse>(afterDismiss.bodyAsText()).suggestions.isEmpty(),
        )

        // The tombstone keeps the key out of the queue and out of memories.
        assertEquals(
            MemorySuggestResult.Dismissed,
            app.database.suggestMemory("landlord", "call on Friday"),
        )
        assertTrue(app.memory.suggestions().isEmpty())
        assertTrue(app.memory.all().none { it.key == "landlord" })
        // Dismissing again is a no-op success on the existing tombstone; only a missing id is 404.
        assertEquals(
            HttpStatusCode.OK,
            builder.client.delete("/memories/suggestions/${dismissed.id}") { bearer(device.token) }.status,
        )
        assertEquals(
            HttpStatusCode.NotFound,
            builder.client.delete("/memories/suggestions/${Long.MAX_VALUE}") { bearer(device.token) }.status,
        )
    }

    private suspend fun AppContext.suggest(key: String, value: String): MemorySuggestion =
        assertIs<MemorySuggestResult.Queued>(database.suggestMemory(key, value)).suggestion

    @Test
    fun `memories list update and delete round-trip`() = withApp { builder, app ->
        app.memory.remember("home city", "Vienna")

        val listed = builder.client.getJson("/memories", BOOTSTRAP)
        assertEquals(HttpStatusCode.OK, listed.status)
        val memories = JudeJson.decodeFromString<MemoriesResponse>(listed.bodyAsText()).memories
        assertEquals(1, memories.size)
        assertEquals("home city", memories.single().key)
        assertEquals("Vienna", memories.single().value)
        assertTrue(memories.single().updatedAt.isNotBlank())

        val updated = builder.client.putJson("/memories/home%20city", BOOTSTRAP, """{"value":"Graz"}""")
        assertEquals(HttpStatusCode.OK, updated.status)
        assertEquals("Graz", JudeJson.decodeFromString<MemoryDto>(updated.bodyAsText()).value)

        val unknown = builder.client.putJson("/memories/unknown", BOOTSTRAP, """{"value":"x"}""")
        assertEquals(HttpStatusCode.NotFound, unknown.status)
        assertTrue(JudeJson.decodeFromString<ErrorBody>(unknown.bodyAsText()).error.isNotBlank())

        val blank = builder.client.putJson("/memories/home%20city", BOOTSTRAP, """{"value":"  "}""")
        assertEquals(HttpStatusCode.BadRequest, blank.status)

        val deleted = builder.client.delete("/memories/home%20city") { bearer(BOOTSTRAP) }
        assertEquals(HttpStatusCode.OK, deleted.status)
        val after = builder.client.getJson("/memories", BOOTSTRAP)
        assertEquals(
            0,
            JudeJson.decodeFromString<MemoriesResponse>(after.bodyAsText()).memories.size,
        )
        assertEquals(
            HttpStatusCode.NotFound,
            builder.client.delete("/memories/home%20city") { bearer(BOOTSTRAP) }.status,
        )
    }

    @Test
    fun `notes save search update and delete round-trip`() = withApp { builder, _ ->
        val saved = builder.client.postJson(
            "/notes",
            BOOTSTRAP,
            """{"title":"wifi","body":"the code is on the router"}""",
        )
        assertEquals(HttpStatusCode.OK, saved.status)
        assertEquals("wifi", JudeJson.decodeFromString<NoteDto>(saved.bodyAsText()).title)

        val replaced = builder.client.postJson(
            "/notes",
            BOOTSTRAP,
            """{"title":"wifi","body":"new code"}""",
        )
        assertEquals(HttpStatusCode.OK, replaced.status)
        assertEquals("new code", JudeJson.decodeFromString<NoteDto>(replaced.bodyAsText()).body)

        builder.client.postJson("/notes", BOOTSTRAP, """{"title":"dentist","body":"Tuesday at nine"}""")

        val all = builder.client.getJson("/notes", BOOTSTRAP)
        assertEquals(HttpStatusCode.OK, all.status)
        assertEquals(
            setOf("wifi", "dentist"),
            JudeJson.decodeFromString<NotesResponse>(all.bodyAsText()).notes.map { it.title }.toSet(),
        )

        val searched = builder.client.getJson("/notes?q=NEW", BOOTSTRAP)
        assertEquals(
            listOf("wifi"),
            JudeJson.decodeFromString<NotesResponse>(searched.bodyAsText()).notes.map { it.title },
        )

        val blank = builder.client.postJson("/notes", BOOTSTRAP, """{"title":" ","body":"x"}""")
        assertEquals(HttpStatusCode.BadRequest, blank.status)

        assertEquals(
            HttpStatusCode.BadRequest,
            builder.client.delete("/notes") { bearer(BOOTSTRAP) }.status,
        )
        assertEquals(
            HttpStatusCode.OK,
            builder.client.delete("/notes?title=wifi") { bearer(BOOTSTRAP) }.status,
        )
        assertEquals(
            HttpStatusCode.NotFound,
            builder.client.delete("/notes?title=wifi") { bearer(BOOTSTRAP) }.status,
        )
        val remaining = builder.client.getJson("/notes", BOOTSTRAP)
        assertEquals(
            listOf("dentist"),
            JudeJson.decodeFromString<NotesResponse>(remaining.bodyAsText()).notes.map { it.title },
        )
    }

    @Test
    fun `lists group items, toggle done, and delete items`() = withApp { builder, _ ->
        val work = builder.client.postJson(
            "/lists/work/items",
            BOOTSTRAP,
            """{"text":"timesheet"}""",
        )
        assertEquals(HttpStatusCode.OK, work.status)
        assertEquals("timesheet", JudeJson.decodeFromString<ListItemDto>(work.bodyAsText()).text)

        builder.client.postJson("/lists/shopping%20list/items", BOOTSTRAP, """{"text":"milk"}""")
        val bread = builder.client.postJson(
            "/lists/shopping%20list/items",
            BOOTSTRAP,
            """{"text":"bread"}""",
        )
        val breadId = JudeJson.decodeFromString<ListItemDto>(bread.bodyAsText()).id

        val grouped = builder.client.getJson("/lists", BOOTSTRAP)
        assertEquals(HttpStatusCode.OK, grouped.status)
        val lists = JudeJson.decodeFromString<ListsResponse>(grouped.bodyAsText()).lists
        assertEquals(listOf("shopping list", "work"), lists.map { it.name })
        assertEquals(listOf("milk", "bread"), lists.first().items.map { it.text })

        val done = builder.client.postJson(
            "/lists/shopping%20list/items/$breadId/done",
            BOOTSTRAP,
            """{"done":true}""",
        )
        assertEquals(HttpStatusCode.OK, done.status)
        val afterDone = JudeJson.decodeFromString<ListsResponse>(
            builder.client.getJson("/lists", BOOTSTRAP).bodyAsText(),
        )
        assertTrue(afterDone.lists.first().items.single { it.text == "bread" }.done)
        assertFalse(afterDone.lists.first().items.single { it.text == "milk" }.done)

        // An item id from another list must not be mutable through this list's path.
        val foreign = builder.client.postJson(
            "/lists/work/items/$breadId/done",
            BOOTSTRAP,
            """{"done":true}""",
        )
        assertEquals(HttpStatusCode.NotFound, foreign.status)

        assertEquals(
            HttpStatusCode.BadRequest,
            builder.client.postJson("/lists/work/items/not-a-number/done", BOOTSTRAP, """{"done":true}""").status,
        )
        assertEquals(
            HttpStatusCode.BadRequest,
            builder.client.postJson("/lists/work/items", BOOTSTRAP, """{"text":" "}""").status,
        )

        assertEquals(
            HttpStatusCode.OK,
            builder.client.delete("/lists/shopping%20list/items/$breadId") { bearer(BOOTSTRAP) }.status,
        )
        val afterDelete = JudeJson.decodeFromString<ListsResponse>(
            builder.client.getJson("/lists", BOOTSTRAP).bodyAsText(),
        )
        assertEquals(listOf("milk"), afterDelete.lists.first().items.map { it.text })
        assertEquals(
            HttpStatusCode.NotFound,
            builder.client.delete("/lists/shopping%20list/items/$breadId") { bearer(BOOTSTRAP) }.status,
        )
    }

    @Test
    fun `error bodies keep the shared shape`() = withApp { builder, _ ->
        val missing = builder.client.putJson("/memories/unknown", BOOTSTRAP, """{"value":"x"}""")
        assertEquals(HttpStatusCode.NotFound, missing.status)
        val body = JudeJson.decodeFromString<ErrorBody>(missing.bodyAsText())
        assertTrue(body.error.isNotBlank())
    }

    private companion object {
        const val BOOTSTRAP = "bootstrap-token"
    }
}
