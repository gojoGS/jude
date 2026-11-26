package dev.jude.server

import dev.jude.contracts.AttachmentInfo
import dev.jude.contracts.ChatMessage
import dev.jude.contracts.Conversation
import dev.jude.contracts.JudeJson
import dev.jude.contracts.MemoryTools
import dev.jude.contracts.NotesTools
import dev.jude.contracts.UsageStats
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
import java.sql.ResultSet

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
            """
            UPDATE conversations
            SET session_id = NULL,
                cost_usd = 0,
                input_tokens = 0,
                output_tokens = 0,
                cached_input_tokens = 0
            WHERE id = ?
            """.trimIndent(),
        ).use { st ->
            st.setString(1, conversationId)
            st.executeUpdate()
        }
        Unit
    }

    /** Adds one finished turn's reported usage to the conversation total. */
    suspend fun addUsage(conversationId: String, usage: UsageStats) = read { conn ->
        if (usage.isEmpty()) return@read
        conn.prepareStatement(
            """
            UPDATE conversations
            SET cost_usd = cost_usd + ?,
                input_tokens = input_tokens + ?,
                output_tokens = output_tokens + ?,
                cached_input_tokens = cached_input_tokens + ?
            WHERE id = ?
            """.trimIndent(),
        ).use { st ->
            st.setDouble(1, usage.costUsd)
            st.setLong(2, usage.inputTokens)
            st.setLong(3, usage.outputTokens)
            st.setLong(4, usage.cachedInputTokens)
            st.setString(5, conversationId)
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
            SELECT id, session_id, title, updated_at, messages,
                   cost_usd, input_tokens, output_tokens, cached_input_tokens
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
                                costUsd = rs.getDouble("cost_usd"),
                                inputTokens = rs.getLong("input_tokens"),
                                outputTokens = rs.getLong("output_tokens"),
                                cachedInputTokens = rs.getLong("cached_input_tokens"),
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
        rememberMemory(conn, key, value)
    }

    private fun rememberMemory(conn: Connection, key: String, value: String): MemoryEntry {
        val cleanKey = cleanMemoryKey(key)
        val cleanValue = cleanMemoryValue(value)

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
        return MemoryEntry(cleanKey, cleanValue, createdAt ?: now, now)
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

    /** Every pending suggestion, newest first. Dismissed keys stay only as tombstones. */
    suspend fun memorySuggestions(): List<MemorySuggestion> = read { conn ->
        conn.createStatement().use { st ->
            st.executeQuery(
                "SELECT id, key, value, conversation_id, created_at FROM memory_suggestions " +
                    "WHERE dismissed_at IS NULL ORDER BY created_at DESC, id DESC",
            ).use { rs ->
                buildList {
                    while (rs.next()) add(rs.toSuggestion())
                }
            }
        }
    }

    /**
     * Inserts or replaces one suggestion for [key]. A key the user already has in memories, or one
     * they dismissed, is reported instead of queued; the tombstone is never cleared here. Never
     * writes memories.
     */
    suspend fun suggestMemory(
        key: String,
        value: String,
        conversationId: String? = null,
    ): MemorySuggestResult = read { conn ->
        val cleanKey = cleanMemoryKey(key)
        val cleanValue = cleanMemoryValue(value)
        if (memoryExists(conn, cleanKey)) return@read MemorySuggestResult.AlreadyRemembered
        if (suggestionDismissed(conn, cleanKey)) return@read MemorySuggestResult.Dismissed

        val now = java.time.Instant.now().toString()
        conn.prepareStatement(
            """
            INSERT INTO memory_suggestions (key, value, conversation_id, created_at)
            VALUES (?, ?, ?, ?)
            ON CONFLICT(key) DO UPDATE SET value = excluded.value,
                                          conversation_id = excluded.conversation_id,
                                          created_at = excluded.created_at
            """.trimIndent(),
        ).use { st ->
            st.setString(1, cleanKey)
            st.setString(2, cleanValue)
            st.setString(3, conversationId)
            st.setString(4, now)
            st.executeUpdate()
        }
        val id = conn.prepareStatement("SELECT id FROM memory_suggestions WHERE key = ?").use { st ->
            st.setString(1, cleanKey)
            st.executeQuery().use { rs -> if (rs.next()) rs.getLong(1) else 0L }
        }
        MemorySuggestResult.Queued(MemorySuggestion(id, cleanKey, cleanValue, conversationId, now))
    }

    /**
     * Accepts one suggestion: upserts it into memories, optionally with the user's [value] edit, and
     * deletes the suggestion in the same transaction. Null means the suggestion is gone.
     */
    suspend fun acceptMemorySuggestion(id: Long, value: String? = null): MemoryEntry? = read { conn ->
        val suggestion = conn.prepareStatement(
            "SELECT id, key, value, conversation_id, created_at FROM memory_suggestions WHERE id = ?",
        ).use { st ->
            st.setLong(1, id)
            st.executeQuery().use { rs -> if (rs.next()) rs.toSuggestion() else null }
        } ?: return@read null

        val previousAutoCommit = conn.autoCommit
        conn.autoCommit = false
        try {
            val entry = rememberMemory(conn, suggestion.key, value ?: suggestion.value)
            conn.prepareStatement("DELETE FROM memory_suggestions WHERE id = ?").use { st ->
                st.setLong(1, id)
                st.executeUpdate()
            }
            conn.commit()
            entry
        } catch (err: Throwable) {
            runCatching { conn.rollback() }
            throw err
        } finally {
            conn.autoCommit = previousAutoCommit
        }
    }

    /**
     * Dismisses one suggestion by keeping it as a tombstone, so the same key is never suggested
     * again; false means no suggestion has this id. Accepting a dismissed suggestion still works.
     */
    suspend fun dismissMemorySuggestion(id: Long): Boolean = read { conn ->
        conn.prepareStatement("UPDATE memory_suggestions SET dismissed_at = ? WHERE id = ?").use { st ->
            st.setString(1, java.time.Instant.now().toString())
            st.setLong(2, id)
            st.executeUpdate() > 0
        }
    }

    private fun memoryExists(conn: Connection, key: String): Boolean =
        conn.prepareStatement("SELECT 1 FROM memories WHERE key = ?").use { st ->
            st.setString(1, key)
            st.executeQuery().use { rs -> rs.next() }
        }

    private fun suggestionDismissed(conn: Connection, key: String): Boolean =
        conn.prepareStatement(
            "SELECT 1 FROM memory_suggestions WHERE key = ? AND dismissed_at IS NOT NULL",
        ).use { st ->
            st.setString(1, key)
            st.executeQuery().use { rs -> rs.next() }
        }

    private fun ResultSet.toSuggestion() = MemorySuggestion(
        id = getLong("id"),
        key = getString("key"),
        value = getString("value"),
        conversationId = getString("conversation_id"),
        createdAt = getString("created_at"),
    )

    private fun cleanMemoryKey(key: String): String {
        val cleanKey = key.trim()
        require(cleanKey.isNotEmpty()) { "memory key must not be blank" }
        require(cleanKey.length <= MemoryTools.MAX_KEY_LENGTH) {
            "memory key must be at most ${MemoryTools.MAX_KEY_LENGTH} characters"
        }
        return cleanKey
    }

    private fun cleanMemoryValue(value: String): String {
        val cleanValue = value.trim()
        require(cleanValue.isNotEmpty()) { "memory value must not be blank" }
        require(cleanValue.length <= MemoryTools.MAX_VALUE_LENGTH) {
            "memory value must be at most ${MemoryTools.MAX_VALUE_LENGTH} characters"
        }
        return cleanValue
    }

    /**
     * Notes matching [query] in title or body, ignoring case, newest update first. A null or blank
     * query returns every note. Filtering happens here rather than in SQL so non-ASCII text matches
     * the same way Kotlin does everywhere else.
     */
    suspend fun notes(query: String?, limit: Int): List<NoteEntry> = read { conn ->
        require(limit >= 1) { "limit must be at least 1" }
        val needle = query?.trim().orEmpty()
        conn.createStatement().use { st ->
            st.executeQuery(
                "SELECT id, title, body, created_at, updated_at FROM notes ORDER BY updated_at DESC, id DESC",
            ).use { rs ->
                buildList {
                    while (rs.next()) {
                        val note = NoteEntry(
                            title = rs.getString("title"),
                            body = rs.getString("body"),
                            createdAt = rs.getString("created_at"),
                            updatedAt = rs.getString("updated_at"),
                        )
                        if (needle.isEmpty() || note.title.contains(needle, ignoreCase = true) ||
                            note.body.contains(needle, ignoreCase = true)
                        ) {
                            add(note)
                        }
                        if (size == limit) break
                    }
                }
            }
        }
    }

    /**
     * Inserts or replaces one note by exact title. Updating keeps the original creation time; a new
     * title is refused once the store is full.
     */
    suspend fun saveNote(title: String, body: String): NoteEntry = read { conn ->
        val cleanTitle = title.trim()
        val cleanBody = body.trim()
        require(cleanTitle.isNotEmpty()) { "note title must not be blank" }
        require(cleanBody.isNotEmpty()) { "note body must not be blank" }
        require(cleanTitle.length <= NotesTools.MAX_TITLE_LENGTH) {
            "note title must be at most ${NotesTools.MAX_TITLE_LENGTH} characters"
        }
        require(cleanBody.length <= NotesTools.MAX_BODY_LENGTH) {
            "note body must be at most ${NotesTools.MAX_BODY_LENGTH} characters"
        }

        val createdAt = conn.prepareStatement("SELECT created_at FROM notes WHERE title = ?").use { st ->
            st.setString(1, cleanTitle)
            st.executeQuery().use { rs -> if (rs.next()) rs.getString(1) else null }
        }
        if (createdAt == null) {
            val count = conn.createStatement().use { st ->
                st.executeQuery("SELECT COUNT(*) FROM notes").use { rs -> if (rs.next()) rs.getInt(1) else 0 }
            }
            require(count < NotesTools.MAX_NOTES) {
                "notes are full (${NotesTools.MAX_NOTES} notes); delete one before adding another"
            }
        }

        val now = java.time.Instant.now().toString()
        conn.prepareStatement(
            """
            INSERT INTO notes (title, body, created_at, updated_at)
            VALUES (?, ?, ?, ?)
            ON CONFLICT(title) DO UPDATE SET body = excluded.body, updated_at = excluded.updated_at
            """.trimIndent(),
        ).use { st ->
            st.setString(1, cleanTitle)
            st.setString(2, cleanBody)
            st.setString(3, createdAt ?: now)
            st.setString(4, now)
            st.executeUpdate()
        }
        NoteEntry(cleanTitle, cleanBody, createdAt ?: now, now)
    }

    /** Deletes one note by exact title; false means the title was not stored. */
    suspend fun deleteNote(title: String): Boolean = read { conn ->
        val cleanTitle = title.trim()
        require(cleanTitle.isNotEmpty()) { "note title must not be blank" }
        require(cleanTitle.length <= NotesTools.MAX_TITLE_LENGTH) {
            "note title must be at most ${NotesTools.MAX_TITLE_LENGTH} characters"
        }
        conn.prepareStatement("DELETE FROM notes WHERE title = ?").use { st ->
            st.setString(1, cleanTitle)
            st.executeUpdate() > 0
        }
    }

    /** Every item on one list in insertion order; list names compare ignoring case. */
    suspend fun listItems(listName: String): List<ListItem> = read { conn ->
        queryListItems(conn, cleanListName(listName))
    }

    private fun queryListItems(conn: Connection, listName: String): List<ListItem> =
        conn.prepareStatement(
            """
            SELECT id, list_name, text, done, created_at, updated_at
            FROM list_items
            WHERE list_name = ? COLLATE NOCASE
            ORDER BY id
            """.trimIndent(),
        ).use { st ->
            st.setString(1, listName)
            st.executeQuery().use { rs ->
                buildList {
                    while (rs.next()) {
                        add(
                            ListItem(
                                id = rs.getLong("id"),
                                listName = rs.getString("list_name"),
                                text = rs.getString("text"),
                                done = rs.getInt("done") != 0,
                                createdAt = rs.getString("created_at"),
                                updatedAt = rs.getString("updated_at"),
                            ),
                        )
                    }
                }
            }
        }

    /** Every list with its undone and total item counts, ordered by name. */
    suspend fun listSummaries(): List<ListSummary> = read { conn ->
        conn.createStatement().use { st ->
            st.executeQuery(
                """
                SELECT list_name,
                       SUM(CASE WHEN done = 0 THEN 1 ELSE 0 END) AS remaining,
                       COUNT(*) AS total
                FROM list_items
                GROUP BY list_name COLLATE NOCASE
                ORDER BY list_name COLLATE NOCASE
                """.trimIndent(),
            ).use { rs ->
                buildList {
                    while (rs.next()) {
                        add(
                            ListSummary(
                                name = rs.getString("list_name"),
                                remaining = rs.getInt("remaining"),
                                total = rs.getInt("total"),
                            ),
                        )
                    }
                }
            }
        }
    }

    /**
     * Appends one item to a list. An existing item with the same text ignoring case is returned with
     * `added = false`; list names compare ignoring case and the stored spelling wins.
     */
    suspend fun addListItem(listName: String, text: String): ListAddResult = read { conn ->
        val cleanName = cleanListName(listName)
        val cleanText = cleanItemText(text)

        val storedName = conn.prepareStatement(
            "SELECT list_name FROM list_items WHERE list_name = ? COLLATE NOCASE LIMIT 1",
        ).use { st ->
            st.setString(1, cleanName)
            st.executeQuery().use { rs -> if (rs.next()) rs.getString(1) else cleanName }
        }

        // Kotlin's ignoreCase covers non-ASCII text that SQLite's NOCASE would treat as different.
        val items = queryListItems(conn, storedName)
        items.firstOrNull { it.text.equals(cleanText, ignoreCase = true) }?.let { existing ->
            return@read ListAddResult(existing, added = false)
        }
        require(items.size < NotesTools.MAX_ITEMS_PER_LIST) {
            "list \"$storedName\" is full (${NotesTools.MAX_ITEMS_PER_LIST} items); remove or clear items first"
        }

        val now = java.time.Instant.now().toString()
        conn.prepareStatement(
            "INSERT INTO list_items (list_name, text, done, created_at, updated_at) VALUES (?, ?, 0, ?, ?)",
        ).use { st ->
            st.setString(1, storedName)
            st.setString(2, cleanText)
            st.setString(3, now)
            st.setString(4, now)
            st.executeUpdate()
        }
        val id = conn.createStatement().use { st ->
            st.executeQuery("SELECT last_insert_rowid()").use { rs -> if (rs.next()) rs.getLong(1) else 0L }
        }
        ListAddResult(
            ListItem(id, storedName, cleanText, done = false, createdAt = now, updatedAt = now),
            added = true,
        )
    }

    /** Marks one stored item done or undone by id; false means the row disappeared. */
    suspend fun setListItemDone(id: Long, done: Boolean): Boolean = read { conn ->
        conn.prepareStatement("UPDATE list_items SET done = ?, updated_at = ? WHERE id = ?").use { st ->
            st.setInt(1, if (done) 1 else 0)
            st.setString(2, java.time.Instant.now().toString())
            st.setLong(3, id)
            st.executeUpdate() > 0
        }
    }

    /** Removes one stored item by id; false means the row disappeared. */
    suspend fun deleteListItem(id: Long): Boolean = read { conn ->
        conn.prepareStatement("DELETE FROM list_items WHERE id = ?").use { st ->
            st.setLong(1, id)
            st.executeUpdate() > 0
        }
    }

    /** Removes every item on a list, or only the done ones, and returns how many were removed. */
    suspend fun clearListItems(listName: String, onlyDone: Boolean): Int = read { conn ->
        val cleanName = cleanListName(listName)
        val sql = if (onlyDone) {
            "DELETE FROM list_items WHERE list_name = ? COLLATE NOCASE AND done = 1"
        } else {
            "DELETE FROM list_items WHERE list_name = ? COLLATE NOCASE"
        }
        conn.prepareStatement(sql).use { st ->
            st.setString(1, cleanName)
            st.executeUpdate()
        }
    }

    private fun cleanListName(listName: String): String {
        val cleanName = listName.trim()
        require(cleanName.isNotEmpty()) { "list name must not be blank" }
        require(cleanName.length <= NotesTools.MAX_LIST_NAME_LENGTH) {
            "list name must be at most ${NotesTools.MAX_LIST_NAME_LENGTH} characters"
        }
        return cleanName
    }

    private fun cleanItemText(text: String): String {
        val cleanText = text.trim()
        require(cleanText.isNotEmpty()) { "item must not be blank" }
        require(cleanText.length <= NotesTools.MAX_ITEM_LENGTH) {
            "item must be at most ${NotesTools.MAX_ITEM_LENGTH} characters"
        }
        return cleanText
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
        /** Bump together with a new [Migration]; fresh and existing databases converge here. */
        const val SCHEMA_VERSION = 6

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
            Migration(2, "conversation usage columns") { conn ->
                ensureColumn(conn, "conversations", "cost_usd", "REAL NOT NULL DEFAULT 0")
                ensureColumn(conn, "conversations", "input_tokens", "INTEGER NOT NULL DEFAULT 0")
                ensureColumn(conn, "conversations", "output_tokens", "INTEGER NOT NULL DEFAULT 0")
                ensureColumn(conn, "conversations", "cached_input_tokens", "INTEGER NOT NULL DEFAULT 0")
            },
            Migration(3, "memories, notes, and lists") { conn ->
                conn.createStatement().use { st ->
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
                        CREATE TABLE IF NOT EXISTS notes (
                            id          INTEGER PRIMARY KEY AUTOINCREMENT,
                            title       TEXT NOT NULL UNIQUE,
                            body        TEXT NOT NULL,
                            created_at  TEXT NOT NULL,
                            updated_at  TEXT NOT NULL
                        )
                        """.trimIndent(),
                    )
                    st.execute(
                        """
                        CREATE TABLE IF NOT EXISTS list_items (
                            id          INTEGER PRIMARY KEY AUTOINCREMENT,
                            list_name   TEXT NOT NULL,
                            text        TEXT NOT NULL,
                            done        INTEGER NOT NULL DEFAULT 0,
                            created_at  TEXT NOT NULL,
                            updated_at  TEXT NOT NULL
                        )
                        """.trimIndent(),
                    )
                    st.execute(
                        """
                        CREATE UNIQUE INDEX IF NOT EXISTS list_items_unique
                        ON list_items(list_name COLLATE NOCASE, text COLLATE NOCASE)
                        """.trimIndent(),
                    )
                    st.execute(
                        "CREATE INDEX IF NOT EXISTS list_items_list ON list_items(list_name COLLATE NOCASE)",
                    )
                }
            },
            Migration(4, "paired devices") { conn ->
                conn.createStatement().use { st ->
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
                }
            },
            Migration(6, "memory suggestions") { conn ->
                conn.createStatement().use { st ->
                    st.execute(
                        """
                        CREATE TABLE IF NOT EXISTS memory_suggestions (
                            id               INTEGER PRIMARY KEY AUTOINCREMENT,
                            key              TEXT NOT NULL UNIQUE,
                            value            TEXT NOT NULL,
                            conversation_id  TEXT,
                            created_at       TEXT NOT NULL,
                            dismissed_at     TEXT
                        )
                        """.trimIndent(),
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
            // Ascending and ending at the target is enough for an ordered history; a number can be
            // reserved by a parallel branch and land before this one, so 1..n is not required here.
            check(
                migrations.zipWithNext().all { (earlier, later) -> later.version > earlier.version } &&
                    migrations.lastOrNull()?.version == targetVersion,
            ) {
                "migrations must be ascending and end at v$targetVersion, got ${migrations.map { it.version }}"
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
        /** Column names come from constants in this file, never from request data. */
        private fun ensureColumn(connection: Connection, table: String, column: String, definition: String) {
            val exists = connection.createStatement().use { st ->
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
            if (!exists) {
                connection.createStatement().use { st ->
                    st.execute("ALTER TABLE $table ADD COLUMN $column $definition")
                }
            }
        }
    }
}

/**
 * Conversation id -> OpenCode session id, created once per conversation under a lock.
 *
 * A stored session that OpenCode no longer knows (the workspace moved, data was cleared) is
 * replaced instead of failing every later turn. [SessionHandle.recreated] lets the route tell the
 * phone that the earlier context did not carry over.
 */
class Sessions(
    private val database: Database,
    private val bridge: OcGateway,
    private val log: Logger = LoggerFactory.getLogger(Sessions::class.java),
) {
    data class SessionHandle(val id: String, val recreated: Boolean)

    private val mutex = Mutex()

    suspend fun ensure(conversationId: String): SessionHandle {
        val stored = database.sessionId(conversationId)
        if (stored != null && bridge.sessionAlive(stored)) {
            return SessionHandle(stored, recreated = false)
        }
        return mutex.withLock {
            val current = database.sessionId(conversationId)
            if (current != null && bridge.sessionAlive(current)) {
                return@withLock SessionHandle(current, recreated = false)
            }
            val created = bridge.createSession()
                ?: throw IllegalStateException("OpenCode session could not be created")
            if (current != null) {
                database.clearSession(conversationId)
                database.setSession(conversationId, created)
                log.warn(
                    "replaced dead session {} with {} for conversation={}",
                    current,
                    created,
                    conversationId,
                )
            } else {
                database.setSession(conversationId, created)
                log.info("created session {} for conversation={}", created, conversationId)
            }
            SessionHandle(created, recreated = current != null)
        }
    }

    /** Always starts a new session, for the retry path when a prompt answers 404. */
    suspend fun recreate(conversationId: String): String = mutex.withLock {
        val previous = database.sessionId(conversationId)
        database.clearSession(conversationId)
        val created = bridge.createSession()
            ?: throw IllegalStateException("OpenCode session could not be created")
        database.setSession(conversationId, created)
        if (previous != null) {
            log.warn("replaced session {} with {} for conversation={}", previous, created, conversationId)
        } else {
            log.info("created session {} for conversation={}", created, conversationId)
        }
        created
    }

    suspend fun reset(conversationId: String) {
        database.deleteConversation(conversationId)
    }
}
