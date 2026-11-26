package dev.jude.server

import dev.jude.contracts.UsageStats
import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals

class DatabaseUsageTest {

    @Test
    fun `an older database gains the usage columns without losing rows`() = runTest {
        val dir = Files.createTempDirectory("jude-db-migration")
        val file = dir.resolve("state.db")
        DriverManager.getConnection("jdbc:sqlite:$file").use { conn ->
            conn.createStatement().use { st ->
                st.execute(
                    """
                    CREATE TABLE conversations (
                        id          TEXT PRIMARY KEY,
                        session_id  TEXT,
                        title       TEXT NOT NULL DEFAULT '',
                        updated_at  INTEGER NOT NULL DEFAULT 0,
                        messages    TEXT NOT NULL DEFAULT '[]',
                        created_at  TEXT NOT NULL
                    )
                    """.trimIndent(),
                )
                st.execute(
                    "INSERT INTO conversations (id, title, updated_at, messages, created_at) " +
                        "VALUES ('c1', 'Old', 10, '[]', '2026-01-01')",
                )
            }
        }

        val database = Database.open(file)
        try {
            val before = database.listConversations().single()
            assertEquals("Old", before.title)
            assertEquals(0.0, before.costUsd)

            database.addUsage(
                "c1",
                UsageStats(costUsd = 0.0031, inputTokens = 1_000, outputTokens = 20, cachedInputTokens = 5),
            )
            database.addUsage(
                "c1",
                UsageStats(costUsd = 0.0010, inputTokens = 500, outputTokens = 5),
            )

            val after = database.listConversations().single()
            assertEquals(0.0041, after.costUsd, 1e-9)
            assertEquals(1_500, after.inputTokens)
            assertEquals(25, after.outputTokens)
            assertEquals(5, after.cachedInputTokens)
            assertEquals("Old", after.title)
        } finally {
            database.close()
        }
    }

    @Test
    fun `clearing a session also clears its accumulated usage`() = runTest {
        val dir = Files.createTempDirectory("jude-db-clear")
        val database = Database.open(dir.resolve("state.db"))
        try {
            database.setSession("c1", "s1")
            database.addUsage("c1", UsageStats(costUsd = 0.5, inputTokens = 10, outputTokens = 2))

            database.clearSession("c1")

            val conversation = database.listConversations().single()
            kotlin.test.assertNull(conversation.sessionID)
            assertEquals(0.0, conversation.costUsd)
            assertEquals(0L, conversation.inputTokens)
            assertEquals(0L, conversation.outputTokens)
        } finally {
            database.close()
        }
    }
}
