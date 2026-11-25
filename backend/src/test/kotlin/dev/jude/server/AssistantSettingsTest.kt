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
        Files.writeString(
            dir.resolve("opencode.json"),
            """
            {
              "default_agent": "jude",
              "futureField": {"keep": true},
              "agents": {
                "jude": {"model": "opencode-go/deepseek-v4.1-flash", "steps": 6},
                "other": {"steps": 3}
              }
            }
            """.trimIndent(),
        )
        return dir to AssistantSettingsService(config(dir), FakeGateway(), dir.resolve("settings.json"))
    }

    @Test
    fun `step write keeps unknown fields, other agents, and formatting-safe json`() = runTest {
        val (dir, service) = prepare()

        val result = service.setSteps(9)

        assertEquals(9, result.steps)
        val root = dev.jude.contracts.JudeJson.decodeFromString<JsonObject>(
            Files.readString(dir.resolve("opencode.json")),
        )
        assertEquals("jude", root["default_agent"]!!.jsonPrimitive.content)
        assertEquals("true", root["futureField"]!!.jsonObject["keep"]!!.jsonPrimitive.content)
        val agents = root["agents"]!!.jsonObject
        assertEquals("9", agents["jude"]!!.jsonObject["steps"]!!.jsonPrimitive.content)
        assertEquals("3", agents["other"]!!.jsonObject["steps"]!!.jsonPrimitive.content)
        assertTrue(
            Files.list(dir).use { files ->
                files.noneMatch { it.fileName.toString().endsWith(".tmp") }
            },
        )
    }

    @Test
    fun `out of range steps never touch the config`() = runTest {
        val (dir, service) = prepare()
        val before = Files.readString(dir.resolve("opencode.json"))

        assertFailsWith<IllegalArgumentException> { service.setSteps(0) }
        assertFailsWith<IllegalArgumentException> { service.setSteps(51) }

        assertEquals(before, Files.readString(dir.resolve("opencode.json")))
    }

    @Test
    fun `a malformed agent shape is refused instead of overwritten`() = runTest {
        val dir = Files.createTempDirectory("jude-settings-broken")
        val broken = """{"agents":{"jude":"not-an-object"}}"""
        Files.writeString(dir.resolve("opencode.json"), broken)
        val service = AssistantSettingsService(
            config(dir),
            FakeGateway(),
            dir.resolve("settings.json"),
        )

        assertFailsWith<IllegalStateException> { service.setSteps(9) }

        assertEquals(broken, Files.readString(dir.resolve("opencode.json")))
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
