package dev.jude.server

import dev.jude.contracts.AttachmentInfo
import dev.jude.contracts.ChatMessage
import dev.jude.contracts.Conversation
import dev.jude.contracts.JudeJson
import dev.jude.contracts.MemoryTools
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

/**
 * SQLite in WAL mode. One connection guarded by a mutex: this service has tiny write volume and
 * correctness beats pool complexity. Every call hops to IO, so JDBC never blocks an event loop.
 */
class Database private constructor(private val connection: Connection) : AutoCloseable {
    private val mutex = Mutex()
    private val log = LoggerFactory.getLogger(Database::class.java)

    private suspend fun <T> read(block: (Connection) -> T): T =
        withContext(Dispatchers.IO) { mutex.withLock { block(connection) } }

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

    /** All memories in stable key order, so prompt composition is deterministic. */
    suspend fun memories(): List<MemoryEntry> = read { conn ->
        conn.prepareStatement(
            "SELECT key, value, created_at, updated_at FROM memories ORDER BY key COLLATE NOCASE, key",
        ).use { st ->
            st.executeQuery().use { rs ->
                buildList {
                    while (rs.next()) {
                        add(
                            MemoryEntry(
                                key = rs.getString("key"),
                                value = rs.getString("value"),
                                createdAt = rs.getString("created_at"),
                                updatedAt = rs.getString("updated_at"),
                            ),
                        )
                    }
                }
            }
        }
    }

    suspend fun memory(key: String): MemoryEntry? = read { conn ->
        conn.prepareStatement(
            "SELECT key, value, created_at, updated_at FROM memories WHERE key = ?",
        ).use { st ->
            st.setString(1, key)
            st.executeQuery().use { rs ->
                if (rs.next()) {
                    MemoryEntry(
                        key = rs.getString("key"),
                        value = rs.getString("value"),
                        createdAt = rs.getString("created_at"),
                        updatedAt = rs.getString("updated_at"),
                    )
                } else {
                    null
                }
            }
        }
    }

    /**
     * Inserts or replaces one memory by key. A key that already exists always updates; a new key is
     * refused once the table is full, so the prompt cannot grow without bound.
     */
    suspend fun rememberMemory(key: String, value: String): MemoryEntry = read { conn ->
        val cleanKey = key.trim()
        val cleanValue = value.trim()
        require(cleanKey.isNotEmpty()) { "memory key must not be blank" }
        require(cleanValue.isNotEmpty()) { "memory value must not be blank" }
        require(cleanKey.length <= MemoryTools.MAX_KEY_LENGTH) {
            "memory key must be at most ${MemoryTools.MAX_KEY_LENGTH} characters"
        }
        require(cleanValue.length <= MemoryTools.MAX_VALUE_LENGTH) {
            "memory value must be at most ${MemoryTools.MAX_VALUE_LENGTH} characters"
        }

        val createdAt = conn.prepareStatement("SELECT created_at FROM memories WHERE key = ?").use { st ->
            st.setString(1, cleanKey)
            st.executeQuery().use { rs -> if (rs.next()) rs.getString(1) else null }
        }
        if (createdAt == null) {
            val count = conn.createStatement().use { st ->
                st.executeQuery("SELECT COUNT(*) FROM memories").use { rs -> if (rs.next()) rs.getInt(1) else 0 }
            }
            require(count < MemoryTools.MAX_ENTRIES) {
                "memory is full (${MemoryTools.MAX_ENTRIES} entries); forget one before adding another"
            }
        }

        val now = java.time.Instant.now().toString()
        conn.prepareStatement(
            """
            INSERT INTO memories (key, value, created_at, updated_at)
            VALUES (?, ?, ?, ?)
            ON CONFLICT(key) DO UPDATE SET value = excluded.value, updated_at = excluded.updated_at
            """.trimIndent(),
        ).use { st ->
            st.setString(1, cleanKey)
            st.setString(2, cleanValue)
            st.setString(3, createdAt ?: now)
            st.setString(4, now)
            st.executeUpdate()
        }
        MemoryEntry(cleanKey, cleanValue, createdAt ?: now, now)
    }

    /** Deletes one memory; false means the key was not stored. */
    suspend fun forgetMemory(key: String): Boolean = read { conn ->
        val cleanKey = key.trim()
        require(cleanKey.isNotEmpty()) { "memory key must not be blank" }
        require(cleanKey.length <= MemoryTools.MAX_KEY_LENGTH) {
            "memory key must be at most ${MemoryTools.MAX_KEY_LENGTH} characters"
        }
        conn.prepareStatement("DELETE FROM memories WHERE key = ?").use { st ->
            st.setString(1, cleanKey)
            st.executeUpdate() > 0
        }
    }

    /** Used only by the one-time import of `config/state.json`; never overwrites newer rows. */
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

    // ------------------------------------------------------------------ devices

    suspend fun insertDevice(id: String, name: String, tokenHash: String, createdAt: String) = read { conn ->
        conn.prepareStatement(
            "INSERT INTO devices (id, name, token_hash, created_at) VALUES (?, ?, ?, ?)",
        ).use { st ->
            st.setString(1, id)
            st.setString(2, name)
            st.setString(3, tokenHash)
            st.setString(4, createdAt)
            st.executeUpdate()
        }
    }

    suspend fun deviceRows(): List<DeviceRow> = read { conn ->
        conn.prepareStatement(
            "SELECT id, name, token_hash, created_at, last_seen_at, revoked_at FROM devices ORDER BY created_at",
        ).use { st ->
            st.executeQuery().use { rs ->
                buildList {
                    while (rs.next()) {
                        add(
                            DeviceRow(
                                id = rs.getString("id"),
                                name = rs.getString("name"),
                                tokenHash = rs.getString("token_hash"),
                                createdAt = rs.getString("created_at"),
                                lastSeenAt = rs.getString("last_seen_at"),
                                revokedAt = rs.getString("revoked_at"),
                            ),
                        )
                    }
                }
            }
        }
    }

    /** One UPDATE, so the previous token stops working at the same moment the new one starts. */
    suspend fun rotateDevice(id: String, tokenHash: String): Boolean = read { conn ->
        conn.prepareStatement(
            "UPDATE devices SET token_hash = ? WHERE id = ? AND revoked_at IS NULL",
        ).use { st ->
            st.setString(1, tokenHash)
            st.setString(2, id)
            st.executeUpdate() > 0
        }
    }

    suspend fun revokeDevice(id: String, revokedAt: String): Boolean = read { conn ->
        conn.prepareStatement(
            "UPDATE devices SET revoked_at = ? WHERE id = ? AND revoked_at IS NULL",
        ).use { st ->
            st.setString(1, revokedAt)
            st.setString(2, id)
            st.executeUpdate() > 0
        }
    }

    suspend fun touchDevice(id: String, lastSeenAt: String) = read { conn ->
        conn.prepareStatement("UPDATE devices SET last_seen_at = ? WHERE id = ?").use { st ->
            st.setString(1, lastSeenAt)
            st.setString(2, id)
            st.executeUpdate()
        }
        Unit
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
        private val log = LoggerFactory.getLogger(Database::class.java)

        fun open(file: Path): Database {
            file.parent?.let { Files.createDirectories(it) }
            val connection = DriverManager.getConnection("jdbc:sqlite:$file")
            connection.createStatement().use { st ->
                st.execute("PRAGMA journal_mode=WAL")
                st.execute("PRAGMA synchronous=NORMAL")
                st.execute("PRAGMA busy_timeout=5000")
                st.execute("PRAGMA foreign_keys=ON")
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
                    """
                    CREATE TABLE IF NOT EXISTS memories (
                        key         TEXT PRIMARY KEY,
                        value       TEXT NOT NULL,
                        created_at  TEXT NOT NULL,
                        updated_at  TEXT NOT NULL
                    )
                    """.trimIndent(),
                )
                st.execute(
                    """
                    CREATE TABLE IF NOT EXISTS devices (
                        id             TEXT PRIMARY KEY,
                        name           TEXT NOT NULL,
                        token_hash     TEXT NOT NULL,
                        created_at     TEXT NOT NULL,
                        last_seen_at   TEXT,
                        revoked_at     TEXT
                    )
                    """.trimIndent(),
                )
                st.execute(
                    "CREATE INDEX IF NOT EXISTS conversations_updated_at ON conversations(updated_at DESC)",
                )
            }
            log.info("sqlite ready at {}", file)
            return Database(connection)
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
