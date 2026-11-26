package dev.jude.server

import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import java.nio.file.Path
import java.sql.Connection
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class DatabaseMigrationTest {
    @Test
    fun `fresh database starts at the current schema version`() = runTest {
        val path = Files.createTempDirectory("jude-migrate-fresh").resolve("state.db")

        Database.open(path).use { database ->
            assertEquals(Database.SCHEMA_VERSION, database.schemaVersion())
            assertEquals(0, database.conversationCount())
            assertTrue(database.attachments().isEmpty())
            assertTrue(database.memorySuggestions().isEmpty())
        }

        assertEquals(Database.SCHEMA_VERSION, rawUserVersion(path))
        DriverManager.getConnection("jdbc:sqlite:$path").use { conn ->
            assertTrue(tableExists(conn, "memory_suggestions"))
            assertTrue(columnExists(conn, "memory_suggestions", "dismissed_at"))
        }
    }

    @Test
    fun `legacy unversioned database migrates to the current schema and keeps data`() = runTest {
        val path = Files.createTempDirectory("jude-migrate-legacy").resolve("state.db")
        legacyFixture(path, userVersion = 0)

        Database.open(path).use { database ->
            assertEquals(Database.SCHEMA_VERSION, database.schemaVersion())

            val conversations = database.listConversations()
            assertEquals(1, conversations.size)
            assertEquals("c1", conversations[0].id)
            assertEquals("ses_old", conversations[0].sessionID)
            assertEquals("Old chat", conversations[0].title)
            assertEquals(1_700_000_000_000, conversations[0].updatedAt)
            assertEquals(1, conversations[0].messages.size)
            assertTrue(conversations[0].messages[0].fromUser)
            assertEquals("hello", conversations[0].messages[0].text)

            val attachment = database.attachment(LEGACY_ATTACHMENT_ID)
            assertEquals("a.png", attachment?.name)
            assertEquals(3, attachment?.size)
        }

        assertEquals(Database.SCHEMA_VERSION, rawUserVersion(path))
    }

    @Test
    fun `a version four database gains the suggestion table and keeps working`() = runTest {
        val path = Files.createTempDirectory("jude-migrate-suggestions").resolve("state.db")
        DriverManager.getConnection("jdbc:sqlite:$path").use { conn ->
            conn.createStatement().use { st ->
                st.execute(
                    """
                    CREATE TABLE memories (
                        key         TEXT PRIMARY KEY,
                        value       TEXT NOT NULL,
                        created_at  TEXT NOT NULL,
                        updated_at  TEXT NOT NULL
                    )
                    """.trimIndent(),
                )
                st.execute(
                    """
                    INSERT INTO memories (key, value, created_at, updated_at)
                    VALUES ('home city', 'Vienna', '2026-01-01T00:00:00Z', '2026-01-01T00:00:00Z')
                    """.trimIndent(),
                )
                st.execute("PRAGMA user_version = 4")
            }
        }

        Database.open(path).use { database ->
            assertEquals(Database.SCHEMA_VERSION, database.schemaVersion())
            assertEquals("Vienna", database.memory("home city")?.value)
            val suggestion = database.suggestMemory("coffee order", "flat white")
            assertEquals("coffee order", (suggestion as MemorySuggestResult.Queued).suggestion.key)
            assertEquals(1, database.memorySuggestions().size)
        }
    }

    @Test
    fun `database newer than the binary is refused`() {
        val path = Files.createTempDirectory("jude-migrate-newer").resolve("state.db")
        legacyFixture(path, userVersion = Database.SCHEMA_VERSION + 1)

        val error = assertFailsWith<IllegalStateException> { Database.open(path) }

        assertTrue(
            error.message.orEmpty().contains("newer than this server supports"),
            "unexpected error: ${error.message}",
        )
        assertEquals(Database.SCHEMA_VERSION + 1, rawUserVersion(path))
    }

    @Test
    fun `a failing migration rolls back every pending step`() {
        val path = Files.createTempDirectory("jude-migrate-rollback").resolve("state.db")

        DriverManager.getConnection("jdbc:sqlite:$path").use { connection ->
            val migrations = listOf(
                Migration(1, "first table") { conn ->
                    conn.createStatement().use { it.execute("CREATE TABLE first (id INTEGER)") }
                },
                Migration(2, "always fails") { conn ->
                    conn.createStatement().use { it.execute("CREATE TABLE second (id INTEGER)") }
                    error("boom")
                },
            )

            val error = assertFailsWith<IllegalStateException> { Database.migrate(connection, migrations, 2) }

            assertTrue(error.message.orEmpty().contains("database left unchanged"))
            assertEquals(0, Database.userVersion(connection))
            assertFalse(tableExists(connection, "first"))
            assertFalse(tableExists(connection, "second"))
            assertTrue(connection.autoCommit)
        }
    }

    private fun legacyFixture(path: Path, userVersion: Int) {
        DriverManager.getConnection("jdbc:sqlite:$path").use { conn ->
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
                    """
                    CREATE TABLE attachments (
                        id          TEXT PRIMARY KEY,
                        name        TEXT NOT NULL,
                        mime        TEXT NOT NULL,
                        size        INTEGER NOT NULL,
                        created_at  TEXT NOT NULL
                    )
                    """.trimIndent(),
                )
                st.execute(
                    "CREATE INDEX conversations_updated_at ON conversations(updated_at DESC)",
                )
                st.execute("PRAGMA user_version = $userVersion")
            }
            conn.prepareStatement(
                """
                INSERT INTO conversations (id, session_id, title, updated_at, messages, created_at)
                VALUES (?, ?, ?, ?, ?, ?)
                """.trimIndent(),
            ).use { st ->
                st.setString(1, "c1")
                st.setString(2, "ses_old")
                st.setString(3, "Old chat")
                st.setLong(4, 1_700_000_000_000)
                st.setString(5, """[{"fromUser":true,"text":"hello"}]""")
                st.setString(6, "2026-01-01T00:00:00Z")
                st.executeUpdate()
            }
            conn.prepareStatement(
                "INSERT INTO attachments (id, name, mime, size, created_at) VALUES (?, ?, ?, ?, ?)",
            ).use { st ->
                st.setString(1, LEGACY_ATTACHMENT_ID)
                st.setString(2, "a.png")
                st.setString(3, "image/png")
                st.setLong(4, 3)
                st.setString(5, "2026-01-01T00:00:00Z")
                st.executeUpdate()
            }
        }
    }

    private fun rawUserVersion(path: Path): Int =
        DriverManager.getConnection("jdbc:sqlite:$path").use { conn -> Database.userVersion(conn) }

    private fun tableExists(connection: Connection, name: String): Boolean =
        connection.prepareStatement(
            "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ?",
        ).use { st ->
            st.setString(1, name)
            st.executeQuery().use { rs -> rs.next() }
        }

    private fun columnExists(connection: Connection, table: String, column: String): Boolean =
        connection.createStatement().use { st ->
            st.executeQuery("PRAGMA table_info($table)").use { rs ->
                var found = false
                while (rs.next()) {
                    if (rs.getString("name") == column) {
                        found = true
                        break
                    }
                }
                found
            }
        }

    private companion object {
        const val LEGACY_ATTACHMENT_ID =
            "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
    }
}
