package dev.jude.server

import dev.jude.contracts.JudeJson
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.slf4j.LoggerFactory
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WorkspaceTest {
    private val log = LoggerFactory.getLogger(WorkspaceTest::class.java)

    private fun config(home: Path) = ServerConfig(
        bind = "127.0.0.1",
        port = 0,
        token = "test-token",
        configFile = home.resolve("config.json"),
        home = home,
        workspace = home.resolve("workspace"),
        opencodePort = 4097,
        opencodeCommand = "opencode",
        agent = "jude",
        mcpPort = 8788,
        feedbackMcpPort = 8789,
        feedbackRepo = "gojoGS/jude",
        githubToken = null,
        attachmentsDir = home.resolve("attachments"),
        databaseFile = home.resolve("state.db"),
        localProperties = null,
        requestTimeoutMs = 5_000,
        turnIdleTimeoutMs = 5_000,
    )

    private fun readJson(path: Path): JsonObject =
        JudeJson.decodeFromString(Files.readString(path))

    private fun judeSteps(root: JsonObject): String =
        root["agents"]!!.jsonObject["jude"]!!.jsonObject["steps"]!!.jsonPrimitive.content

    @Test
    fun `prepare creates the directory, marker and agent config`() {
        val home = Files.createTempDirectory("jude-workspace")
        val config = config(home)

        Workspace.prepare(config, log)

        val workspace = config.workspace.toRealPath()
        assertTrue(Files.isDirectory(workspace))
        val marker = readJson(workspace.resolve(".jude-workspace"))
        assertTrue(marker["id"]!!.jsonPrimitive.content.isNotBlank())
        assertTrue(marker["createdAt"]!!.jsonPrimitive.content.isNotBlank())
        val generated = readJson(workspace.resolve("opencode.json"))
        assertEquals("jude", generated["default_agent"]!!.jsonPrimitive.content)
        assertEquals("6", judeSteps(generated))
    }

    @Test
    fun `a saved step limit appears in the generated agent config`() {
        val home = Files.createTempDirectory("jude-workspace-steps")
        home.resolve("settings.json").writeText("""{"steps":9}""")

        Workspace.prepare(config(home), log)

        val generated = readJson(home.resolve("workspace/opencode.json"))
        assertEquals("9", judeSteps(generated))
    }

    @Test
    fun `an existing agent config is regenerated instead of appended`() {
        val home = Files.createTempDirectory("jude-workspace-old")
        val config = config(home)
        Files.createDirectories(config.workspace)
        config.workspace.resolve("opencode.json").writeText("""{"stale":true,"agents":{"jude":{"steps":1}}}""")

        Workspace.prepare(config, log)

        val generated = readJson(config.workspace.resolve("opencode.json"))
        assertNull(generated["stale"])
        assertEquals("6", judeSteps(generated))
        assertNotNull(generated["mcp"])
    }

    @Test
    fun `write regenerates after a settings change and keeps the marker`() {
        val home = Files.createTempDirectory("jude-workspace-write")
        val config = config(home)
        Workspace.prepare(config, log)
        val markerBefore = readJson(config.workspace.resolve(".jude-workspace"))

        home.resolve("settings.json").writeText("""{"steps":12}""")
        Workspace.write(config, log)

        val generated = readJson(config.workspace.resolve("opencode.json"))
        assertEquals("12", judeSteps(generated))
        assertEquals(markerBefore, readJson(config.workspace.resolve(".jude-workspace")))
    }

    @Test
    fun `the template resource loads`() {
        val template = Workspace.template()

        assertEquals("jude", template["default_agent"]!!.jsonPrimitive.content)
        assertEquals("6", judeSteps(template))
    }
}
