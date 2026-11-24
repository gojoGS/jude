package dev.jude.server

import dev.jude.contracts.AttachmentInfo
import dev.jude.contracts.ChatMessage
import dev.jude.contracts.Conversation
import dev.jude.contracts.JudeJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import java.nio.file.Files
import java.nio.file.Path
import java.sql.Connection
import java.sql.DriverManager

/** One ordered schema step. Never edit a released entry: bump [Database.SCHEMA_VERSION] and append. */
internal class Migration(
    val version: Int,
    val description: String,
    val apply: (Connection) -> Unit,
)

/**
 * SQLite in WAL mode. One connection guarded by a mutex: this service has tiny write volume and
 * correctness beats pool complexity. Every call hops to IO, so JDBC never blocks an event loop.
 */
class Database private constructor(private val connection: Connection) : AutoCloseable {
    private val mutex = Mutex()
    private val log = LoggerFactory.getLogger(Database::class.java)

    private suspend fun <T> read(block: (Connection) -> T): T =
        withContext(Dispatchers.IO) { mutex.withLock { block(connection) } }

    /** Current `PRAGMA user_version`; exposed for startup checks and migration tests. */
    suspend fun schemaVersion(): Int = read { conn -> userVersion(conn) }

    suspend fun conversationCount(): Int = read { conn ->
        conn.createStatement().use { st ->
            st.executeQuery("SELECT COUNT(*) FROM conversations").use { rs ->
                if (rs.next()) rs.getInt(1) else 0
            }
        }
    }

    suspend fun sessionId(conversationId: String): String? = read { conn ->
        conn.prepareStatement("SELECT session_id FROM conversations WHERE id = ?").use { st ->
            st.setString(1, conversationId)
            st.executeQuery().use { rs -> if (rs.next()) rs.getString(1) else null }
        }
    }

    suspend fun setSession(conversationId: String, sessionId: String) = read { conn ->
        conn.prepareStatement(
            """
            INSERT INTO conversations (id, session_id, title, updated_at, messages, created_at)
            VALUES (?, ?, '', 0, '[]', ?)
            ON CONFLICT(id) DO UPDATE SET session_id = excluded.session_id
            """.trimIndent(),
        ).use { st ->
            st.setString(1, conversationId)
            st.setString(2, sessionId)
            st.setString(3, java.time.Instant.now().toString())
            st.executeUpdate()
        }
    }

    /**
     * Drops the OpenCode mapping but keeps the transcript row. An empty conversation snapshot
     * calls this so a reused id (app reinstall, restored backup) cannot resume an old session.
     */
    suspend fun clearSession(conversationId: String) = read { conn ->
        conn.prepareStatement(
            "UPDATE conversations SET session_id = NULL WHERE id = ?",
        ).use { st ->
            st.setString(1, conversationId)
            st.executeUpdate()
        }
        Unit
    }

    suspend fun deleteConversation(conversationId: String) = read { conn ->
        conn.prepareStatement("DELETE FROM conversations WHERE id = ?").use { st ->
            st.setString(1, conversationId)
            st.executeUpdate()
        }
    }

    suspend fun listConversations(): List<Conversation> = read { conn ->
        conn.prepareStatement(
            """
            SELECT id, session_id, title, updated_at, messages
            FROM conversations
            ORDER BY updated_at DESC
            """.trimIndent(),
        ).use { st ->
            st.executeQuery().use { rs ->
                buildList {
                    while (rs.next()) {
                        add(
                            Conversation(
                                id = rs.getString("id"),
                                sessionID = rs.getString("session_id"),
                                title = rs.getString("title"),
                                updatedAt = rs.getLong("updated_at"),
                                messages = decodeMessages(rs.getString("messages")),
                            ),
                        )
                    }
                }
            }
        }
    }

    data class Snapshot(val title: String, val updatedAt: Long, val messages: List<ChatMessage>)

    /** Last-writer-wins by client clock; an older snapshot is acknowledged but not applied. */
    suspend fun putSnapshot(conversationId: String, snapshot: Snapshot): Pair<Boolean, Long> = read { conn ->
        val existing = conn.prepareStatement(
            "SELECT updated_at FROM conversations WHERE id = ?",
        ).use { st ->
            st.setString(1, conversationId)
            st.executeQuery().use { rs -> if (rs.next()) rs.getLong(1) else 0L }
        }
        if (existing > 0 && snapshot.updatedAt < existing) {
            return@read false to existing
        }
        conn.prepareStatement(
            """
            INSERT INTO conversations (id, session_id, title, updated_at, messages, created_at)
            VALUES (?, NULL, ?, ?, ?, ?)
            ON CONFLICT(id) DO UPDATE SET title = excluded.title,
                                          updated_at = excluded.updated_at,
                                          messages = excluded.messages
            """.trimIndent(),
        ).use { st ->
            st.setString(1, conversationId)
            st.setString(2, snapshot.title)
            st.setLong(3, snapshot.updatedAt)
            st.setString(4, JudeJson.encodeToString(snapshot.messages))
            st.setString(5, java.time.Instant.now().toString())
            st.executeUpdate()
        }
        true to snapshot.updatedAt
    }

    suspend fun attachment(id: String): AttachmentInfo? = read { conn ->
        conn.prepareStatement("SELECT id, name, mime, size FROM attachments WHERE id = ?").use { st ->
            st.setString(1, id)
            st.executeQuery().use { rs ->
                if (rs.next()) {
                    AttachmentInfo(rs.getString("id"), rs.getString("name"), rs.getString("mime"), rs.getLong("size"))
                } else {
                    null
                }
            }
        }
    }

    suspend fun attachments(): List<AttachmentInfo> = read { conn ->
        conn.createStatement().use { st ->
            st.executeQuery("SELECT id, name, mime, size FROM attachments").use { rs ->
                buildList {
                    while (rs.next()) {
                        add(
                            AttachmentInfo(
                                rs.getString("id"),
                                rs.getString("name"),
                                rs.getString("mime"),
                                rs.getLong("size"),
                            ),
                        )
                    }
                }
            }
        }
    }

    suspend fun insertAttachment(info: AttachmentInfo) = read { conn ->
        conn.prepareStatement(
            "INSERT OR IGNORE INTO attachments (id, name, mime, size, created_at) VALUES (?, ?, ?, ?, ?)",
        ).use { st ->
            st.setString(1, info.id)
            st.setString(2, info.name)
            st.setString(3, info.mime)
            st.setLong(4, info.size)
            st.setString(5, java.time.Instant.now().toString())
            st.executeUpdate()
        }
    }

    suspend fun deleteAttachment(id: String) = read { conn ->
        conn.prepareStatement("DELETE FROM attachments WHERE id = ?").use { st ->
            st.setString(1, id)
            st.executeUpdate()
        }
    }

    /** Used only by the one-time import of `server/state.json`; never overwrites newer rows. */
    suspend fun importConversation(
        id: String,
        sessionId: String?,
        title: String,
        updatedAt: Long,
        messagesJson: String,
        createdAt: String,
    ) = read { conn ->
        conn.prepareStatement(
            """
            INSERT OR IGNORE INTO conversations (id, session_id, title, updated_at, messages, created_at)
            VALUES (?, ?, ?, ?, ?, ?)
            """.trimIndent(),
        ).use { st ->
            st.setString(1, id)
            st.setString(2, sessionId)
            st.setString(3, title)
            st.setLong(4, updatedAt)
            st.setString(5, messagesJson)
            st.setString(6, createdAt)
            st.executeUpdate()
        }
    }

    private fun decodeMessages(json: String?): List<ChatMessage> {        if (json.isNullOrBlank()) return emptyList()
        return runCatching { JudeJson.decodeFromString<List<ChatMessage>>(json) }
            .getOrElse {
                log.warn("dropping unreadable message snapshot: {}", it.message)
                emptyList()
            }
    }

    override fun close() {
        runCatching { connection.close() }
    }

    companion object {
        /** Bump together with a new [Migration]; fresh and existing databases converge here. */
        const val SCHEMA_VERSION = 1

        private val log = LoggerFactory.getLogger(Database::class.java)

        /**
         * Ordered schema history. Migration 1 is the original `CREATE TABLE` block: unversioned
         * databases (user_version 0) already have those tables, so it must stay idempotent.
         */
        internal val migrations: List<Migration> = listOf(
            Migration(1, "conversations and attachments") { conn ->
                conn.createStatement().use { st ->
                    st.execute(
                        """
                        CREATE TABLE IF NOT EXISTS conversations (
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
                        CREATE TABLE IF NOT EXISTS attachments (
                            id          TEXT PRIMARY KEY,
                            name        TEXT NOT NULL,
                            mime        TEXT NOT NULL,
                            size        INTEGER NOT NULL,
                            created_at  TEXT NOT NULL
                        )
                        """.trimIndent(),
                    )
                    st.execute(
                        "CREATE INDEX IF NOT EXISTS conversations_updated_at ON conversations(updated_at DESC)",
                    )
                }
            },
        )

        fun open(file: Path): Database {
            file.parent?.let { Files.createDirectories(it) }
            val connection = DriverManager.getConnection("jdbc:sqlite:$file")
            try {
                connection.createStatement().use { st ->
                    st.execute("PRAGMA journal_mode=WAL")
                    st.execute("PRAGMA synchronous=NORMAL")
                    st.execute("PRAGMA busy_timeout=5000")
                    st.execute("PRAGMA foreign_keys=ON")
                }
                migrate(connection)
            } catch (err: Throwable) {
                runCatching { connection.close() }
                throw err
            }
            log.info("sqlite ready at {} (schema v{})", file, SCHEMA_VERSION)
            return Database(connection)
        }

        /**
         * Applies every migration newer than the database in one transaction and records the new
         * version, so a failure leaves the file at its previous version. Refuses a database
         * written by a newer binary instead of letting missing tables surface as query errors.
         */
        internal fun migrate(
            connection: Connection,
            migrations: List<Migration> = Companion.migrations,
            targetVersion: Int = SCHEMA_VERSION,
        ) {
            check(migrations.map { it.version } == (1..targetVersion).toList()) {
                "migrations must be numbered 1..$targetVersion in order, got ${migrations.map { it.version }}"
            }
            val from = userVersion(connection)
            if (from > targetVersion) {
                throw IllegalStateException(
                    "database schema version $from is newer than this server supports ($targetVersion); " +
                        "upgrade the server or restore a database backup",
                )
            }
            val pending = migrations.filter { it.version > from }
            if (pending.isEmpty()) return

            val previousAutoCommit = connection.autoCommit
            connection.autoCommit = false
            try {
                pending.forEach { migration ->
                    log.info("applying schema migration {} ({})", migration.version, migration.description)
                    migration.apply(connection)
                }
                connection.createStatement().use { st -> st.execute("PRAGMA user_version = $targetVersion") }
                connection.commit()
                log.info("schema migrated v{} -> v{}", from, targetVersion)
            } catch (err: Throwable) {
                runCatching { connection.rollback() }
                throw IllegalStateException(
                    "schema migration v$from -> v$targetVersion failed; database left unchanged",
                    err,
                )
            } finally {
                connection.autoCommit = previousAutoCommit
            }
        }

        internal fun userVersion(connection: Connection): Int =
            connection.createStatement().use { st ->
                st.executeQuery("PRAGMA user_version").use { rs -> if (rs.next()) rs.getInt(1) else 0 }
            }
    }
}

/** Conversation id -> OpenCode session id, created once per conversation under a lock. */
class Sessions(
    private val database: Database,
    private val bridge: OcGateway,
    private val log: Logger = LoggerFactory.getLogger(Sessions::class.java),
) {
    private val mutex = Mutex()

    suspend fun ensure(conversationId: String): String {
        database.sessionId(conversationId)?.let { return it }
        return mutex.withLock {
            database.sessionId(conversationId)?.let { return@withLock it }
            val created = bridge.createSession()
                ?: throw IllegalStateException("OpenCode session could not be created")
            database.setSession(conversationId, created)
            log.info("created session {} for conversation={}", created, conversationId)
            created
        }
    }

    suspend fun reset(conversationId: String) {
        database.deleteConversation(conversationId)
    }
}
