package dev.jude.server

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals

class ConfigTest {

    private fun writeConfig(dir: Path, json: String): Path =
        dir.resolve("config.json").also { it.writeText(json) }

    private fun escape(value: String) = value.replace("\\", "\\\\")

    @Test
    fun `runtime paths default inside home`() {
        val home = Files.createTempDirectory("jude-home")
        val file = writeConfig(Files.createTempDirectory("jude-config"), """{"token":"t"}""")

        val config = ServerConfig.load(file.toString(), homeOverride = home)

        assertEquals(home.toAbsolutePath().normalize(), config.home)
        assertEquals(home.resolve("workspace"), config.workspace)
        assertEquals(home.resolve("state.db"), config.databaseFile)
        assertEquals(home.resolve("attachments"), config.attachmentsDir)
        assertEquals(home.resolve("pairing.txt"), config.pairingFile)
        assertEquals(home.resolve("settings.json"), config.settingsFile)
    }

    @Test
    fun `a relative runtime path resolves against home not the config file`() {
        val home = Files.createTempDirectory("jude-home")
        val file = writeConfig(
            Files.createTempDirectory("jude-config"),
            """{"token":"t","workspace":"agent-home"}""",
        )

        val config = ServerConfig.load(file.toString(), homeOverride = home)

        assertEquals(home.resolve("agent-home"), config.workspace)
    }

    @Test
    fun `an absolute runtime path wins`() {
        val home = Files.createTempDirectory("jude-home")
        val absolute = Files.createTempDirectory("jude-absolute-workspace")
        val file = writeConfig(
            Files.createTempDirectory("jude-config"),
            """{"token":"t","workspace":"${escape(absolute.toString())}"}""",
        )

        val config = ServerConfig.load(file.toString(), homeOverride = home)

        assertEquals(absolute.toAbsolutePath().normalize(), config.workspace)
    }

    @Test
    fun `home config is found before the repo layouts`() {
        val home = Files.createTempDirectory("jude-home")
        val file = writeConfig(home, """{"token":"t"}""")

        val config = ServerConfig.load(homeOverride = home)

        assertEquals(file.toAbsolutePath().normalize(), config.configFile)
    }
}
