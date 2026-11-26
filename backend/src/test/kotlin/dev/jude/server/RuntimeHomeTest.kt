package dev.jude.server

import org.slf4j.LoggerFactory
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RuntimeHomeTest {
    private val log = LoggerFactory.getLogger(RuntimeHomeTest::class.java)

    private fun config(legacy: Path, home: Path) = ServerConfig(
        bind = "127.0.0.1",
        port = 0,
        token = "test-token",
        configFile = legacy.resolve("config.json"),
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

    @Test
    fun `legacy runtime files are adopted once`() {
        val legacy = Files.createTempDirectory("jude-legacy-runtime")
        val home = Files.createTempDirectory("jude-new-home")
        Files.writeString(legacy.resolve("state.db"), "db")
        Files.writeString(legacy.resolve("settings.json"), """{"model":"x"}""")
        Files.writeString(legacy.resolve("config.json"), """{"token":"keep"}""")
        Files.createDirectories(legacy.resolve("attachments"))
        Files.writeString(legacy.resolve("attachments/abc"), "bytes")
        Files.createDirectories(legacy.resolve("tls"))
        Files.writeString(legacy.resolve("tls/cert.pem"), "cert")
        val config = config(legacy, home)

        RuntimeHome.adopt(config, log)

        assertEquals("db", Files.readString(home.resolve("state.db")))
        assertEquals("""{"model":"x"}""", Files.readString(home.resolve("settings.json")))
        assertEquals("bytes", Files.readString(home.resolve("attachments/abc")))
        assertEquals("cert", Files.readString(home.resolve("tls/cert.pem")))
        assertFalse(Files.exists(legacy.resolve("state.db")))
        assertFalse(Files.exists(legacy.resolve("attachments")))
        assertTrue(Files.exists(legacy.resolve("config.json")))

        // A second run is a no-op because the new home already has a database.
        Files.writeString(legacy.resolve("pairing.txt"), "late")
        RuntimeHome.adopt(config, log)
        assertTrue(Files.exists(legacy.resolve("pairing.txt")))
        assertFalse(Files.exists(home.resolve("pairing.txt")))
    }
}
