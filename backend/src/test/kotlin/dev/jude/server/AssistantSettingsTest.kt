package dev.jude.server

import dev.jude.contracts.ModelOption
import dev.jude.contracts.ModelSelection
import dev.jude.contracts.UsageStats
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AssistantSettingsTest {

    private class FakeGateway : OcGateway {
        var agent = AgentDetails(ModelSelection("opencode-go", "deepseek-v4.1-flash"), 6)
        var models = listOf(
            ModelOption("opencode-go", "deepseek-v4.1-flash", "DeepSeek V4.1 Flash"),
            ModelOption("opencode", "deepseek-v4.1-flash-free", "DeepSeek V4.1 Flash Free"),
        )

        override suspend fun waitForTools(timeoutMs: Long) = true
        override suspend fun createSession(): String? = "s1"
        override suspend fun sessionAlive(sessionId: String): Boolean = true
        override suspend fun prompt(sessionId: String, text: String, files: List<JsonObject>) =
            OcResponse(true, 200, JsonObject(emptyMap()), "")
        override suspend fun interrupt(sessionId: String) = OcResponse(true, 200, JsonObject(emptyMap()), "")
        override suspend fun sessionTitle(sessionId: String): String? = null
        override suspend fun models(): List<ModelOption>? = models
        override suspend fun agent(name: String): AgentDetails? = agent
        override suspend fun switchModel(sessionId: String, model: ModelSelection) = true
        override suspend fun usage(sessionId: String, sinceMs: Long): UsageStats? = null
    }

    private fun config(dir: Path) = ServerConfig(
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

    private fun prepare(): Pair<Path, AssistantSettingsService> {
        val dir = Files.createTempDirectory("jude-settings")
        return dir to AssistantSettingsService(config(dir), FakeGateway(), dir.resolve("settings.json"))
    }

    private fun readJson(path: Path): JsonObject =
        dev.jude.contracts.JudeJson.decodeFromString(Files.readString(path))

    private fun generatedSteps(dir: Path): String =
        readJson(dir.resolve("opencode.json"))["agents"]!!.jsonObject["jude"]!!
            .jsonObject["steps"]!!.jsonPrimitive.content

    @Test
    fun `step write lands in settings and regenerates the workspace config`() = runTest {
        val (dir, service) = prepare()

        val result = service.setSteps(9)

        assertEquals(9, result.steps)
        assertEquals("9", readJson(dir.resolve("settings.json"))["steps"]!!.jsonPrimitive.content)
        assertEquals("9", generatedSteps(dir))
        assertEquals(
            "jude",
            readJson(dir.resolve("opencode.json"))["default_agent"]!!.jsonPrimitive.content,
        )
        assertTrue(
            Files.list(dir).use { files ->
                files.noneMatch { it.fileName.toString().endsWith(".tmp") }
            },
        )
    }

    @Test
    fun `out of range steps never touch settings or the workspace`() = runTest {
        val (dir, service) = prepare()
        service.setSteps(7)
        val settingsBefore = Files.readString(dir.resolve("settings.json"))
        val workspaceBefore = Files.readString(dir.resolve("opencode.json"))

        assertFailsWith<IllegalArgumentException> { service.setSteps(0) }
        assertFailsWith<IllegalArgumentException> { service.setSteps(51) }

        assertEquals(settingsBefore, Files.readString(dir.resolve("settings.json")))
        assertEquals(workspaceBefore, Files.readString(dir.resolve("opencode.json")))
    }

    @Test
    fun `malformed settings are ignored instead of blocking startup`() = runTest {
        val dir = Files.createTempDirectory("jude-settings-broken")
        Files.writeString(dir.resolve("settings.json"), "{not json")
        val service = AssistantSettingsService(
            config(dir),
            FakeGateway(),
            dir.resolve("settings.json"),
        )

        assertNull(service.model())
        assertEquals("", service.instructions())
        assertEquals(9, service.setSteps(9).steps)
        assertNotNull(readJson(dir.resolve("settings.json"))["steps"])
    }

    @Test
    fun `instructions are written, reloaded, and cleared`() = runTest {
        val (dir, service) = prepare()
        assertEquals("", service.instructions())

        val saved = service.setInstructions("Call me Barth.\r\nKeep replies short.")
        assertEquals("Call me Barth.\nKeep replies short.", saved.instructions)
        assertEquals(
            "Call me Barth.\nKeep replies short.",
            readJson(dir.resolve("settings.json"))["instructions"]!!.jsonPrimitive.content,
        )

        val reloaded = AssistantSettingsService(config(dir), FakeGateway(), dir.resolve("settings.json"))
        assertEquals("Call me Barth.\nKeep replies short.", reloaded.instructions())

        val cleared = service.setInstructions("")
        assertEquals("", cleared.instructions)
        assertNull(readJson(dir.resolve("settings.json"))["instructions"])
        assertEquals("", service.instructions())
    }

    @Test
    fun `instructions over the cap are rejected without touching the file`() = runTest {
        val (dir, service) = prepare()
        service.setInstructions("keep me")
        val before = Files.readString(dir.resolve("settings.json"))

        assertFailsWith<IllegalArgumentException> { service.setInstructions("x".repeat(2_001)) }

        assertEquals(before, Files.readString(dir.resolve("settings.json")))
        assertEquals("keep me", service.instructions())
    }

    @Test
    fun `model override is validated, persisted, and cleared`() = runTest {
        val (dir, service) = prepare()
        Files.writeString(dir.resolve("settings.json"), """{"futureField":"keep"}""")

        assertFailsWith<IllegalArgumentException> {
            service.setModel(ModelSelection("opencode-go", "not-a-model"))
        }
        assertEquals(
            """{"futureField":"keep"}""",
            Files.readString(dir.resolve("settings.json")).trim(),
        )

        val saved = service.setModel(ModelSelection("opencode-go", "deepseek-v4.1-flash"))
        assertEquals("deepseek-v4.1-flash", saved.model?.id)
        assertEquals("deepseek-v4.1-flash", saved.effectiveModel?.id)
        val root = dev.jude.contracts.JudeJson.decodeFromString<JsonObject>(
            Files.readString(dir.resolve("settings.json")),
        )
        assertEquals("keep", root["futureField"]!!.jsonPrimitive.content)
        assertEquals(
            "opencode-go",
            root["model"]!!.jsonObject["providerID"]!!.jsonPrimitive.content,
        )

        val cleared = service.setModel(null)
        assertNull(cleared.model)
        assertEquals("deepseek-v4.1-flash", cleared.effectiveModel?.id)
        val clearedRoot = dev.jude.contracts.JudeJson.decodeFromString<JsonObject>(
            Files.readString(dir.resolve("settings.json")),
        )
        assertNull(clearedRoot["model"])
        assertEquals("keep", clearedRoot["futureField"]!!.jsonPrimitive.content)
    }

    @Test
    fun `reloading settings picks up the saved model`() = runTest {
        val (dir, service) = prepare()
        service.setModel(ModelSelection("opencode-go", "deepseek-v4.1-flash"))

        val reloaded = AssistantSettingsService(config(dir), FakeGateway(), dir.resolve("settings.json"))
        assertEquals("deepseek-v4.1-flash", reloaded.model()?.id)
    }
}
