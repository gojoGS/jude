package dev.jude.server

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SonioxTest {
    @Test
    fun `property parsing ignores comments and spacing`() {
        val text = """
            # secrets
            sdk.dir=C\:\\Android
            soniox.apiKey = abc123
        """.trimIndent()
        assertEquals("abc123", SonioxKeys.parseProperty(text, "soniox.apiKey"))
        assertNull(SonioxKeys.parseProperty(text, "soniox.otherKey"))
    }

    @Test
    fun `unknown usage types fail before any network call`() {
        val keys = SonioxKeys(config())
        assertFailsWith<IllegalArgumentException> { 
            kotlinx.coroutines.runBlocking { keys.mint("bogus", null) }
        }
    }

    private fun config(): ServerConfig {
        val dir = java.nio.file.Files.createTempDirectory("jude-soniox")
        return ServerConfig(
            bind = "127.0.0.1",
            port = 0,
            token = "t",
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
    }
}
