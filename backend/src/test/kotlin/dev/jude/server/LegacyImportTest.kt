package dev.jude.server

import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.io.path.writeBytes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class LegacyImportTest {
    @Test
    fun `imports conversations and copies attachment bytes`() = runTest {
        val dir = Files.createTempDirectory("jude-legacy")
        val attachmentId = "b".repeat(64)
        dir.resolve("attachments").createDirectories()
        dir.resolve("attachments").resolve(attachmentId).writeBytes(byteArrayOf(1, 2, 3))
        dir.resolve("state.json").writeText(
            """
            {
              "conversations": {
                "c1": {
                  "sessionID": "ses_abc",
                  "title": "Old chat",
                  "updatedAt": 1700000000000,
                  "messages": [{"fromUser": true, "text": "hello"}]
                }
              },
              "attachments": {
                "$attachmentId": { "id": "$attachmentId", "name": "a.png", "mime": "image/png", "size": 3 }
              }
            }
            """.trimIndent(),
        )

        val config = testConfig(dir)
        val database = Database.open(dir.resolve("state.db"))
        val store = Attachments(dir.resolve("new-attachments"), database)
        try {
            LegacyStateImport(config, database, store).run()

            val conversations = database.listConversations()
            assertEquals(1, conversations.size)
            assertEquals("ses_abc", conversations[0].sessionID)
            assertEquals("Old chat", conversations[0].title)
            assertEquals(1, conversations[0].messages.size)
            // The import indexes the transcript, so recall works before the first snapshot push.
            assertEquals(listOf("c1"), database.searchConversations("hello", 5, null).map { it.conversationId })

            val info = assertNotNull(database.attachment(attachmentId))
            assertEquals("a.png", info.name)
            assertTrue(Files.isRegularFile(store.pathFor(attachmentId)))

            // Second run is a no-op: the table is no longer empty.
            LegacyStateImport(config, database, store).run()
            assertEquals(1, database.listConversations().size)
        } finally {
            database.close()
        }
    }

    private fun testConfig(dir: java.nio.file.Path) = ServerConfig(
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
        attachmentsDir = dir.resolve("new-attachments"),
        databaseFile = dir.resolve("state.db"),
        localProperties = null,
        requestTimeoutMs = 5_000,
        turnIdleTimeoutMs = 5_000,
    )
}
