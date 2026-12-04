package dev.jude.server

import dev.jude.contracts.BackupConversation
import dev.jude.contracts.BackupExportResponse
import dev.jude.contracts.BackupList
import dev.jude.contracts.BackupListItem
import dev.jude.contracts.BackupMemory
import dev.jude.contracts.BackupMemorySuggestion
import dev.jude.contracts.BackupNote
import dev.jude.contracts.BackupPayload
import dev.jude.contracts.BackupRestoreResponse
import dev.jude.contracts.BackupSettings
import dev.jude.contracts.ChatMessage
import dev.jude.contracts.DeviceTokenResponse
import dev.jude.contracts.ErrorBody
import dev.jude.contracts.JudeJson
import dev.jude.contracts.ListsResponse
import dev.jude.contracts.MemoriesResponse
import dev.jude.contracts.ModelOption
import dev.jude.contracts.ModelSelection
import dev.jude.contracts.NotesResponse
import dev.jude.contracts.ReminderRecord
import dev.jude.contracts.RemindersResponse
import dev.jude.contracts.RemindersUpdate
import dev.jude.contracts.UsageStats
import io.ktor.client.HttpClient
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
import kotlin.test.assertTrue

class BackupRoutesTest {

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
        val dir = Files.createTempDirectory("jude-backup-route")
        val databaseDatabase = Database.open(dir.resolve("state.db"))
        val config = testConfig(dir)
        val gateway = NoopGateway()
        val app = AppContext(
            config = config,
            database = databaseDatabase,
            devices = Devices(databaseDatabase),
            pairing = PairingCodes(config.pairingFile),
            readiness = Readiness().apply {
                opencode.set(true)
                events.set(true)
                tools.set(true)
            },
            device = DeviceChannel(),
            bridge = gateway,
            sessions = Sessions(databaseDatabase, gateway),
            turns = TurnRegistry(),
            attachments = Attachments(dir.resolve("attachments"), databaseDatabase),
            soniox = SonioxKeys(config),
            limits = Limits(),
            settings = AssistantSettingsService(config, gateway, dir.resolve("settings.json")),
            scope = this,
            memory = MemoryService(databaseDatabase),
            notes = NotesService(databaseDatabase),
        )
        try {
            testApplication {
                application { module(app) }
                block(this, app)
            }
        } finally {
            databaseDatabase.close()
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

    private suspend fun HttpClient.export(token: String = BOOTSTRAP): BackupExportResponse {
        val response = get("/backup/export") { bearer(token) }
        assertEquals(HttpStatusCode.OK, response.status)
        return JudeJson.decodeFromString(response.bodyAsText())
    }

    private suspend fun HttpClient.restore(
        payload: BackupPayload,
        mode: String,
        token: String = BOOTSTRAP,
    ): HttpResponse = post("/backup/restore?mode=$mode") {
        bearer(token)
        json()
        setBody(JudeJson.encodeToString(BackupPayload.serializer(), payload))
    }

    private suspend fun HttpClient.putSnapshot(id: String, messages: List<ChatMessage>, updatedAt: Long) {
        val body = JudeJson.encodeToString(
            BackupConversation(id = id, title = "Trip notes", updatedAt = updatedAt, messages = messages)
                .let { conversation ->
                    dev.jude.contracts.ConversationSnapshot(
                        title = conversation.title,
                        updatedAt = conversation.updatedAt,
                        messages = conversation.messages,
                    )
                },
        )
        val response = put("/conversations/$id") {
            bearer(BOOTSTRAP)
            json()
            setBody(body)
        }
        assertEquals(HttpStatusCode.OK, response.status)
    }

    @Test
    fun `export carries the user data and no device credentials`() = withApp { builder, app ->
        val device = builder.client.device("Pixel 8")
        builder.client.putSnapshot(
            "conv-1",
            listOf(
                ChatMessage(fromUser = true, text = "where did we park"),
                ChatMessage(text = "Level 3, bay 12"),
            ),
            1_700_000_000_000L,
        )
        app.memory.remember("car", "blue estate")
        app.database.suggestMemory("vet", "Tuesday at nine")
        app.notes.noteSave("wifi", "the code is on the router")
        app.notes.listAdd("shopping", "milk")
        app.settings.applyBackup(
            BackupSettings(instructions = "Call me Barth", steps = 8),
            replace = true,
        )

        val raw = builder.client.get("/backup/export") { bearer(device.token) }
        assertEquals(HttpStatusCode.OK, raw.status)
        val body = raw.bodyAsText()

        // Credentials and device rows are not part of an export.
        assertFalse(body.contains(device.token))
        assertFalse(body.contains("tokenHash"))
        assertFalse(body.contains("Pixel 8"))
        assertFalse(body.contains("devices"))
        assertFalse(body.contains("attachments"))

        val exported = JudeJson.decodeFromString<BackupExportResponse>(body)
        assertEquals(Database.SCHEMA_VERSION, exported.schemaVersion)
        val data = exported.data
        val conversation = data.conversations.single()
        assertEquals("conv-1", conversation.id)
        assertEquals("Trip notes", conversation.title)
        assertEquals(listOf("where did we park", "Level 3, bay 12"), conversation.messages.map { it.text })
        assertEquals("blue estate", data.memories.single().value)
        assertEquals("vet", data.suggestions.single().key)
        assertEquals("wifi", data.notes.single().title)
        assertEquals("milk", data.lists.single().items.single().text)
        assertEquals("Call me Barth", data.settings.instructions)
        assertEquals(8, data.settings.steps)
    }

    @Test
    fun `backup routes require a paired token`() = withApp { builder, _ ->
        assertEquals(HttpStatusCode.Unauthorized, builder.client.get("/backup/export").status)
        assertEquals(
            HttpStatusCode.Unauthorized,
            builder.client.post("/backup/restore?mode=merge") {
                contentType(ContentType.Application.Json)
                setBody("{}")
            }.status,
        )
    }

    @Test
    fun `restore replace wipes each kind and writes the payload`() = withApp { builder, app ->
        builder.client.putSnapshot(
            "old-conv",
            listOf(ChatMessage(fromUser = true, text = "old question")),
            1_700_000_000_000L,
        )
        app.memory.remember("old key", "old value")
        app.notes.noteSave("old note", "old body")
        app.notes.listAdd("old list", "old item")
        app.settings.applyBackup(BackupSettings(instructions = "old instructions"), replace = true)

        val payload = BackupPayload(
            conversations = listOf(
                BackupConversation(
                    id = "new-conv",
                    title = "Restored",
                    updatedAt = 1_700_000_100_000L,
                    messages = listOf(ChatMessage(fromUser = true, text = "restored question")),
                ),
            ),
            memories = listOf(BackupMemory(key = "new key", value = "new value", updatedAt = "2026-01-01T00:00:00Z")),
            notes = listOf(BackupNote(title = "new note", body = "new body")),
            lists = listOf(BackupList(name = "new list", items = listOf(BackupListItem(text = "new item", done = true)))),
            settings = BackupSettings(instructions = "new instructions"),
        )
        val response = builder.client.restore(payload, "replace")
        assertEquals(HttpStatusCode.OK, response.status)
        val counts = JudeJson.decodeFromString<BackupRestoreResponse>(response.bodyAsText())
        assertEquals("replace", counts.mode)
        assertEquals(1, counts.conversations)
        assertEquals(1, counts.memories)
        assertEquals(1, counts.notes)
        assertEquals(1, counts.lists)
        assertEquals(1, counts.listItems)

        val exported = builder.client.export().data
        assertEquals(listOf("new-conv"), exported.conversations.map { it.id })
        assertEquals(listOf("new key"), exported.memories.map { it.key })
        assertEquals(listOf("new note"), exported.notes.map { it.title })
        assertEquals(setOf("new list"), exported.lists.map { it.name }.toSet())
        assertEquals("new instructions", exported.settings.instructions)
        // The restored conversation is searchable through the normal index.
        assertEquals(
            listOf("new-conv"),
            app.database.searchConversations("restored question", 5).map { it.conversationId },
        )
    }

    @Test
    fun `restore merge keeps existing rows and only adds what is missing`() = withApp { builder, app ->
        builder.client.putSnapshot(
            "existing-conv",
            listOf(ChatMessage(fromUser = true, text = "keep me")),
            1_700_000_000_000L,
        )
        app.memory.remember("home", "Vienna")
        app.notes.noteSave("wifi", "old code")
        app.notes.listAdd("shopping", "milk")
        app.settings.applyBackup(
            BackupSettings(instructions = "existing instructions", steps = 8),
            replace = true,
        )

        val payload = BackupPayload(
            conversations = listOf(
                BackupConversation(
                    id = "existing-conv",
                    title = "Overwritten?",
                    updatedAt = 1_800_000_000_000L,
                    messages = listOf(ChatMessage(fromUser = true, text = "should not replace")),
                ),
                BackupConversation(
                    id = "added-conv",
                    title = "Added",
                    updatedAt = 1_700_000_000_500L,
                    messages = listOf(ChatMessage(fromUser = true, text = "added thread")),
                ),
            ),
            memories = listOf(
                BackupMemory(key = "home", value = "Graz"),
                BackupMemory(key = "work", value = "the studio"),
            ),
            notes = listOf(
                BackupNote(title = "wifi", body = "new code"),
                BackupNote(title = "dentist", body = "Tuesday at nine"),
            ),
            lists = listOf(
                BackupList(
                    name = "Shopping",
                    items = listOf(
                        BackupListItem(text = "MILK", done = true),
                        BackupListItem(text = "bread", done = true),
                    ),
                ),
            ),
            suggestions = listOf(
                dev.jude.contracts.BackupMemorySuggestion(key = "sister", value = "Anna"),
            ),
            settings = BackupSettings(instructions = "backup instructions", steps = 4),
        )

        val response = builder.client.restore(payload, "merge")
        assertEquals(HttpStatusCode.OK, response.status)
        val counts = JudeJson.decodeFromString<BackupRestoreResponse>(response.bodyAsText())
        assertEquals("merge", counts.mode)
        assertEquals(1, counts.conversations)
        assertEquals(1, counts.memories)
        assertEquals(1, counts.notes)
        assertEquals(1, counts.lists)
        assertEquals(1, counts.listItems)

        val exported = builder.client.export().data
        assertEquals(setOf("existing-conv", "added-conv"), exported.conversations.map { it.id }.toSet())
        val kept = exported.conversations.single { it.id == "existing-conv" }
        assertEquals("keep me", kept.messages.single().text)
        assertEquals("Trip notes", kept.title)
        assertEquals("Vienna", exported.memories.single { it.key == "home" }.value)
        assertEquals("the studio", exported.memories.single { it.key == "work" }.value)
        assertEquals("old code", exported.notes.single { it.title == "wifi" }.body)
        assertEquals("Tuesday at nine", exported.notes.single { it.title == "dentist" }.body)
        assertEquals(1, exported.lists.single().items.count { it.text == "milk" })
        assertTrue(exported.lists.single().items.single { it.text == "bread" }.done)
        // Existing settings are not replaced by a merge.
        assertEquals("existing instructions", exported.settings.instructions)
        assertEquals(8, exported.settings.steps)
    }

    @Test
    fun `restore merge fills settings that are still empty`() = withApp { builder, app ->
        assertTrue(app.settings.instructions().isEmpty())

        val response = builder.client.restore(
            BackupPayload(settings = BackupSettings(instructions = "from the backup", steps = 6)),
            "merge",
        )
        assertEquals(HttpStatusCode.OK, response.status)
        assertEquals("from the backup", app.settings.instructions())
        assertEquals(6, app.settings.steps())

        // A replacing restore with empty values clears the knobs again.
        assertEquals(
            HttpStatusCode.OK,
            builder.client.restore(BackupPayload(settings = BackupSettings()), "replace").status,
        )
        assertEquals("", app.settings.instructions())
        assertEquals(null, app.settings.steps())
    }

    @Test
    fun `malformed bodies and modes are rejected with a readable message`() = withApp { builder, _ ->
        val broken = builder.client.post("/backup/restore?mode=merge") {
            bearer(BOOTSTRAP)
            contentType(ContentType.Application.Json)
            setBody("""{"conversations": [""")
        }
        assertEquals(HttpStatusCode.BadRequest, broken.status)
        assertTrue(JudeJson.decodeFromString<ErrorBody>(broken.bodyAsText()).error.isNotBlank())

        val badMode = builder.client.post("/backup/restore?mode=overwrite") {
            bearer(BOOTSTRAP)
            contentType(ContentType.Application.Json)
            setBody("{}")
        }
        assertEquals(HttpStatusCode.BadRequest, badMode.status)
        assertEquals(
            "mode must be \"replace\" or \"merge\"",
            JudeJson.decodeFromString<ErrorBody>(badMode.bodyAsText()).error,
        )
    }

    @Test
    fun `a bad entry rolls the whole transaction back`() = withApp { builder, app ->
        app.memory.remember("survivor", "still here")
        app.notes.noteSave("survivor note", "still here too")

        val response = builder.client.restore(
            BackupPayload(
                memories = listOf(
                    BackupMemory(key = "valid", value = "stored"),
                    BackupMemory(key = " ", value = "blank key"),
                ),
                notes = listOf(BackupNote(title = "also wasted", body = "body")),
            ),
            "replace",
        )
        assertEquals(HttpStatusCode.BadRequest, response.status)
        assertTrue(JudeJson.decodeFromString<ErrorBody>(response.bodyAsText()).error.contains("blank"))

        // Replace had already wiped both tables inside the transaction; the failed entry must
        // restore them, not leave the wipe behind.
        val exported = builder.client.export().data
        assertEquals(listOf("survivor"), exported.memories.map { it.key })
        assertEquals(listOf("survivor note"), exported.notes.map { it.title })
    }

    @Test
    fun `merge keeps dismissed suggestion tombstones`() = withApp { builder, app ->
        val suggestion = app.database.suggestMemory("landlord", "call on Thursday") as MemorySuggestResult.Queued
        app.database.dismissMemorySuggestion(suggestion.suggestion.id)

        val response = builder.client.restore(
            BackupPayload(suggestions = listOf(BackupMemorySuggestion(key = "landlord", value = "Friday"))),
            "merge",
        )
        assertEquals(HttpStatusCode.OK, response.status)
        val counts = JudeJson.decodeFromString<BackupRestoreResponse>(response.bodyAsText())
        assertEquals(0, counts.suggestions)
        assertEquals(MemorySuggestResult.Dismissed, app.database.suggestMemory("landlord", "Monday"))
    }

    @Test
    fun `restored lists and notes appear on the reading routes`() = withApp { builder, _ ->
        val response = builder.client.restore(
            BackupPayload(
                notes = listOf(BackupNote(title = "wifi", body = "the code")),
                lists = listOf(
                    BackupList(name = "shopping", items = listOf(BackupListItem(text = "milk"))),
                ),
            ),
            "replace",
        )
        assertEquals(HttpStatusCode.OK, response.status)
        val notes = builder.client.get("/notes") { bearer(BOOTSTRAP) }
        assertEquals("wifi", JudeJson.decodeFromString<NotesResponse>(notes.bodyAsText()).notes.single().title)
        val lists = builder.client.get("/lists") { bearer(BOOTSTRAP) }
        assertEquals("milk", JudeJson.decodeFromString<ListsResponse>(lists.bodyAsText()).lists.single().items.single().text)
        val memories = builder.client.get("/memories") { bearer(BOOTSTRAP) }
        assertTrue(JudeJson.decodeFromString<MemoriesResponse>(memories.bodyAsText()).memories.isEmpty())
    }

    @Test
    fun `the paired phone can store and read back its reminder mirror`() = withApp { builder, _ ->
        val device = builder.client.device("Pixel 8")
        val row = ReminderRecord(
            id = 77L,
            triggerAt = 1_786_000_000_000L,
            label = "Renew the passport",
            note = "Reference 1234",
            createdAt = 1_767_000_000_000L,
        )
        val body = JudeJson.encodeToString(
            RemindersUpdate.serializer(),
            RemindersUpdate(listOf(row)),
        )

        val written = builder.client.put("/reminders") {
            bearer(device.token)
            json()
            setBody(body)
        }
        assertEquals(HttpStatusCode.OK, written.status)

        val read = builder.client.get("/reminders") { bearer(device.token) }
        assertEquals(HttpStatusCode.OK, read.status)
        val snapshot = JudeJson.decodeFromString<RemindersResponse>(read.bodyAsText())
        assertEquals(listOf(row), snapshot.reminders)
        assertTrue(snapshot.updatedAt > 0L)
    }

    private companion object {
        const val BOOTSTRAP = "bootstrap-token"
    }
}
