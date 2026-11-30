package dev.jude.server

import dev.jude.contracts.AttachmentInfo
import dev.jude.contracts.BackupConversation
import dev.jude.contracts.BackupList
import dev.jude.contracts.BackupListItem
import dev.jude.contracts.BackupMemory
import dev.jude.contracts.BackupMemorySuggestion
import dev.jude.contracts.BackupNote
import dev.jude.contracts.BackupPayload
import dev.jude.contracts.BackupRestoreResponse
import dev.jude.contracts.BackupSettings
import dev.jude.contracts.ChatMessage
import dev.jude.contracts.Conversation
import dev.jude.contracts.ConversationSnapshot
import dev.jude.contracts.ConversationTools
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

private val WHITESPACE = Regex("\\s+")

/** Runs [block] as one transaction and restores the previous auto-commit even on failure. */
private inline fun <T> inTransaction(connection: Connection, block: () -> T): T {
    val previousAutoCommit = connection.autoCommit
    connection.autoCommit = false
    try {
        val result = block()
        connection.commit()
        return result
    } catch (
        // Any throwable must roll the transaction back before it escapes; rethrowing is required.
        @Suppress("TooGenericExceptionCaught") err: Throwable,
    ) {
        runCatching { connection.rollback() }
        throw err
    } finally {
        connection.autoCommit = previousAutoCommit
    }
}

/** One short snippet, whitespace collapsed; an overlong body keeps the first 199 characters. */
internal fun clampSnippet(raw: String): String {
    val clean = raw.replace(WHITESPACE, " ").trim()
    if (clean.length <= dev.jude.contracts.ConversationTools.SNIPPET_CHARS) return clean
    return clean.take(dev.jude.contracts.ConversationTools.SNIPPET_CHARS - 1).trimEnd() + "…"
}

/**
 * SQLite in WAL mode. One connection guarded by a mutex: this service has tiny write volume and
 * correctness beats pool complexity. Every call hops to IO, so JDBC never blocks an event loop.
 */
// The schema and its statements share one connection and one migration history. Growth is capped
// by scripts/file-size-budget.txt, which only ratchets down.
@Suppress("LargeClass", "TooManyFunctions")
class Database private constructor(private val connection: Connection) : AutoCloseable {
    private val mutex = Mutex()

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
        inTransaction(conn) {
            deleteConversationIndex(conn, conversationId)
            conn.prepareStatement("DELETE FROM conversations WHERE id = ?").use { st ->
                st.setString(1, conversationId)
                st.executeUpdate()
            }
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

    data class ConversationHit(
        val conversationId: String,
        val title: String,
        val updatedAt: Long,
        val snippet: String,
    )

    /**
     * Last-writer-wins by client clock; an older snapshot is acknowledged but not applied. The
     * transcript index is rebuilt in the same transaction, so a failed reindex leaves both the
     * snapshot and the index at their previous state.
     */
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
        inTransaction(conn) {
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
            indexConversation(conn, conversationId, snapshot.title, snapshot.messages)
        }
        true to snapshot.updatedAt
    }

    /**
     * Lexical recall over transcript snippets, newest first only when FTS5 is unavailable. [query]
     * is always handed to FTS as one quoted phrase, so punctuation cannot become syntax.
     */
    suspend fun searchConversations(
        query: String,
        limit: Int,
        sinceMillis: Long? = null,
        excludeConversationId: String? = null,
    ): List<ConversationHit> = read { conn ->
        val cleanQuery = query.trim()
        require(cleanQuery.isNotEmpty()) { "query must not be blank" }
        require(cleanQuery.length <= ConversationTools.MAX_QUERY_LENGTH) {
            "query must be at most ${ConversationTools.MAX_QUERY_LENGTH} characters"
        }
        require(limit in 1..ConversationTools.MAX_LIMIT) {
            "limit must be between 1 and ${ConversationTools.MAX_LIMIT}"
        }
        // Nothing searchable in punctuation alone; an empty FTS phrase would be a syntax error.
        if (cleanQuery.none { it.isLetterOrDigit() }) return@read emptyList()
        if (ftsTableExists(conn)) {
            searchWithFts(conn, cleanQuery, limit, sinceMillis, excludeConversationId)
        } else {
            searchWithLike(conn, cleanQuery, limit, sinceMillis, excludeConversationId)
        }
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
        } catch (
            // Any throwable must roll the transaction back before it escapes; rethrowing is required.
            @Suppress("TooGenericExceptionCaught") err: Throwable,
        ) {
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
        inTransaction(conn) {
            val inserted = conn.prepareStatement(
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
            // An imported transcript must be searchable without waiting for the next snapshot push.
            if (inserted > 0) indexConversation(conn, id, title, parseMessages(messagesJson))
        }
    }

    // ------------------------------------------------------------------ backup

    /**
     * Everything a backup carries. Only the user's own rows: devices, tokens, attachment bytes,
     * Spotify, SMS, the event log, and self-test state never reach this payload.
     */
    suspend fun backupPayload(settings: BackupSettings): BackupPayload = BackupPayload(
        conversations = listConversations().map { conversation ->
            BackupConversation(
                id = conversation.id,
                title = conversation.title.orEmpty(),
                updatedAt = conversation.updatedAt,
                messages = conversation.messages,
            )
        },
        memories = memories().map { entry ->
            BackupMemory(key = entry.key, value = entry.value, updatedAt = entry.updatedAt)
        },
        suggestions = memorySuggestions().map { suggestion ->
            BackupMemorySuggestion(
                key = suggestion.key,
                value = suggestion.value,
                createdAt = suggestion.createdAt,
            )
        },
        notes = notes(null, NotesTools.MAX_NOTES).map { note ->
            BackupNote(title = note.title, body = note.body)
        },
        lists = listSummaries().map { summary ->
            BackupList(
                name = summary.name,
                items = listItems(summary.name).map { item ->
                    BackupListItem(text = item.text, done = item.done)
                },
            )
        },
        settings = settings,
    )

    /**
     * Applies one `backend.json` in a single transaction, so a rejected entry leaves every table at
     * its previous state. Replace wipes a kind before writing; merge keeps what is already stored
     * and only adds missing ids, keys, titles, and list items. Conversations always go through the
     * snapshot normalizer and the transcript indexer, exactly like `PUT /conversations/{id}`.
     */
    // One transaction over every kind in the backup: the length is the number of tables, and the
    // order is the restore contract. Moving pieces out would break the all-or-nothing guarantee.
    @Suppress("LongMethod", "CyclomaticComplexMethod")
    suspend fun restoreBackup(payload: BackupPayload, replace: Boolean): BackupRestoreResponse =
        read { conn ->
            inTransaction(conn) {
                if (replace) wipeBackupTables(conn)
                val now = java.time.Instant.now().toString()
                var conversations = 0
                var memories = 0
                var suggestions = 0
                var notes = 0
                var lists = 0
                var listItems = 0

                for (restored in payload.conversations) {
                    val id = restored.id.trim()
                    require(validConversationId(id)) {
                        "invalid conversation id \"${restored.id.take(40)}\""
                    }
                    if (conversationExists(conn, id)) continue
                    val snapshot = normalizeSnapshot(
                        ConversationSnapshot(
                            title = restored.title,
                            updatedAt = restored.updatedAt,
                            messages = restored.messages,
                        ),
                    )
                    conn.prepareStatement(
                        """
                        INSERT INTO conversations (id, session_id, title, updated_at, messages, created_at)
                        VALUES (?, NULL, ?, ?, ?, ?)
                        ON CONFLICT(id) DO UPDATE SET title = excluded.title,
                                                      updated_at = excluded.updated_at,
                                                      messages = excluded.messages
                        """.trimIndent(),
                    ).use { st ->
                        st.setString(1, id)
                        st.setString(2, snapshot.title)
                        st.setLong(3, snapshot.updatedAt)
                        st.setString(4, JudeJson.encodeToString(snapshot.messages))
                        st.setString(5, now)
                        st.executeUpdate()
                    }
                    indexConversation(conn, id, snapshot.title, snapshot.messages)
                    conversations++
                }

                for (restored in payload.memories) {
                    val key = cleanMemoryKey(restored.key)
                    val value = cleanMemoryValue(restored.value)
                    if (memoryExists(conn, key)) continue
                    val count = conn.createStatement().use { st ->
                        st.executeQuery("SELECT COUNT(*) FROM memories").use { rs ->
                            if (rs.next()) rs.getInt(1) else 0
                        }
                    }
                    require(count < MemoryTools.MAX_ENTRIES) {
                        "memory is full (${MemoryTools.MAX_ENTRIES} entries); delete one before restoring"
                    }
                    val stamp = restored.updatedAt.trim().ifEmpty { now }
                    conn.prepareStatement(
                        "INSERT INTO memories (key, value, created_at, updated_at) VALUES (?, ?, ?, ?)",
                    ).use { st ->
                        st.setString(1, key)
                        st.setString(2, value)
                        st.setString(3, stamp)
                        st.setString(4, stamp)
                        st.executeUpdate()
                    }
                    memories++
                }

                for (restored in payload.suggestions) {
                    val key = cleanMemoryKey(restored.key)
                    val value = cleanMemoryValue(restored.value)
                    // A tombstone already means "never suggest this key again"; merge keeps it.
                    if (suggestionRowExists(conn, key)) continue
                    conn.prepareStatement(
                        """
                        INSERT INTO memory_suggestions (key, value, conversation_id, created_at)
                        VALUES (?, ?, NULL, ?)
                        """.trimIndent(),
                    ).use { st ->
                        st.setString(1, key)
                        st.setString(2, value)
                        st.setString(3, restored.createdAt.trim().ifEmpty { now })
                        st.executeUpdate()
                    }
                    suggestions++
                }

                for (restored in payload.notes) {
                    val title = restored.title.trim()
                    val body = restored.body.trim()
                    require(title.isNotEmpty()) { "note title must not be blank" }
                    require(body.isNotEmpty()) { "note body must not be blank" }
                    require(title.length <= NotesTools.MAX_TITLE_LENGTH) {
                        "note title must be at most ${NotesTools.MAX_TITLE_LENGTH} characters"
                    }
                    require(body.length <= NotesTools.MAX_BODY_LENGTH) {
                        "note body must be at most ${NotesTools.MAX_BODY_LENGTH} characters"
                    }
                    if (noteExists(conn, title)) continue
                    val count = conn.createStatement().use { st ->
                        st.executeQuery("SELECT COUNT(*) FROM notes").use { rs ->
                            if (rs.next()) rs.getInt(1) else 0
                        }
                    }
                    require(count < NotesTools.MAX_NOTES) {
                        "notes are full (${NotesTools.MAX_NOTES} notes); delete one before restoring"
                    }
                    conn.prepareStatement(
                        "INSERT INTO notes (title, body, created_at, updated_at) VALUES (?, ?, ?, ?)",
                    ).use { st ->
                        st.setString(1, title)
                        st.setString(2, body)
                        st.setString(3, now)
                        st.setString(4, now)
                        st.executeUpdate()
                    }
                    notes++
                }

                for (restored in payload.lists) {
                    val name = cleanListName(restored.name)
                    val storedName = conn.prepareStatement(
                        "SELECT list_name FROM list_items WHERE list_name = ? COLLATE NOCASE LIMIT 1",
                    ).use { st ->
                        st.setString(1, name)
                        st.executeQuery().use { rs -> if (rs.next()) rs.getString(1) else name }
                    }
                    val items = queryListItems(conn, storedName).toMutableList()
                    var wroteItem = false
                    for (restoredItem in restored.items) {
                        val text = cleanItemText(restoredItem.text)
                        if (items.any { it.text.equals(text, ignoreCase = true) }) continue
                        require(items.size < NotesTools.MAX_ITEMS_PER_LIST) {
                            "list \"$storedName\" is full (${NotesTools.MAX_ITEMS_PER_LIST} items); " +
                                "remove or clear items before restoring"
                        }
                        conn.prepareStatement(
                            """
                            INSERT INTO list_items (list_name, text, done, created_at, updated_at)
                            VALUES (?, ?, ?, ?, ?)
                            """.trimIndent(),
                        ).use { st ->
                            st.setString(1, storedName)
                            st.setString(2, text)
                            st.setInt(3, if (restoredItem.done) 1 else 0)
                            st.setString(4, now)
                            st.setString(5, now)
                            st.executeUpdate()
                        }
                        items += ListItem(
                            id = 0,
                            listName = storedName,
                            text = text,
                            done = restoredItem.done,
                            createdAt = now,
                            updatedAt = now,
                        )
                        listItems++
                        wroteItem = true
                    }
                    if (wroteItem) lists++
                }

                BackupRestoreResponse(
                    mode = if (replace) {
                        dev.jude.contracts.BackupRestoreModes.REPLACE
                    } else {
                        dev.jude.contracts.BackupRestoreModes.MERGE
                    },
                    conversations = conversations,
                    memories = memories,
                    suggestions = suggestions,
                    notes = notes,
                    lists = lists,
                    listItems = listItems,
                )
            }
        }

    private fun conversationExists(conn: Connection, id: String): Boolean =
        conn.prepareStatement("SELECT 1 FROM conversations WHERE id = ?").use { st ->
            st.setString(1, id)
            st.executeQuery().use { rs -> rs.next() }
        }

    private fun suggestionRowExists(conn: Connection, key: String): Boolean =
        conn.prepareStatement("SELECT 1 FROM memory_suggestions WHERE key = ?").use { st ->
            st.setString(1, key)
            st.executeQuery().use { rs -> rs.next() }
        }

    private fun noteExists(conn: Connection, title: String): Boolean =
        conn.prepareStatement("SELECT 1 FROM notes WHERE title = ?").use { st ->
            st.setString(1, title)
            st.executeQuery().use { rs -> rs.next() }
        }

    /** Replace mode: every restorable kind is emptied before the payload is written. */
    private fun wipeBackupTables(conn: Connection) {
        if (ftsTableExists(conn)) {
            conn.createStatement().use { st -> st.executeUpdate("DELETE FROM conversation_messages_fts") }
        }
        conn.createStatement().use { st ->
            // conversation_messages follows through ON DELETE CASCADE with foreign_keys=ON.
            st.executeUpdate("DELETE FROM conversations")
            st.executeUpdate("DELETE FROM memories")
            st.executeUpdate("DELETE FROM memory_suggestions")
            st.executeUpdate("DELETE FROM notes")
            st.executeUpdate("DELETE FROM list_items")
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

    private fun decodeMessages(json: String?): List<ChatMessage> = parseMessages(json)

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
            Migration(5, "conversation message index") { conn ->
                conn.createStatement().use { st ->
                    st.execute(
                        """
                        CREATE TABLE IF NOT EXISTS conversation_messages (
                            id              INTEGER PRIMARY KEY AUTOINCREMENT,
                            conversation_id TEXT NOT NULL REFERENCES conversations(id) ON DELETE CASCADE,
                            message_index   INTEGER NOT NULL,
                            from_user       INTEGER NOT NULL DEFAULT 0,
                            text            TEXT NOT NULL
                        )
                        """.trimIndent(),
                    )
                    st.execute(
                        "CREATE INDEX IF NOT EXISTS conversation_messages_conversation " +
                            "ON conversation_messages(conversation_id)",
                    )
                }
                // FTS5 is optional at the driver level: without it search uses LIKE instead.
                runCatching {
                    conn.createStatement().use { st ->
                        st.execute(
                            """
                            CREATE VIRTUAL TABLE IF NOT EXISTS conversation_messages_fts USING fts5(
                                conversation_id UNINDEXED,
                                title,
                                body,
                                tokenize = 'unicode61'
                            )
                            """.trimIndent(),
                        )
                    }
                }
                // Threads written before this migration must be searchable straight away.
                backfillConversationIndex(conn)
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

        internal fun parseMessages(json: String?): List<ChatMessage> {
            if (json.isNullOrBlank()) return emptyList()
            return runCatching { JudeJson.decodeFromString<List<ChatMessage>>(json) }
                .getOrElse {
                    log.warn("dropping unreadable message snapshot: {}", it.message)
                    emptyList()
                }
        }

        /** True when migration 5 could create the FTS5 table; otherwise search falls back to LIKE. */
        private fun ftsTableExists(connection: Connection): Boolean =
            connection.prepareStatement(
                "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = 'conversation_messages_fts'",
            ).use { st -> st.executeQuery().use { rs -> rs.next() } }

        private fun deleteConversationIndex(connection: Connection, conversationId: String) {
            if (ftsTableExists(connection)) {
                connection.prepareStatement(
                    "DELETE FROM conversation_messages_fts WHERE conversation_id = ?",
                ).use { st ->
                    st.setString(1, conversationId)
                    st.executeUpdate()
                }
            }
            connection.prepareStatement(
                "DELETE FROM conversation_messages WHERE conversation_id = ?",
            ).use { st ->
                st.setString(1, conversationId)
                st.executeUpdate()
            }
        }

        /**
         * Rebuilds one conversation's rows and FTS entries. Delete-then-insert makes a repeated push
         * idempotent; an empty transcript keeps one title-only row so the title stays searchable.
         */
        internal fun indexConversation(
            connection: Connection,
            conversationId: String,
            title: String,
            messages: List<ChatMessage>,
        ) {
            deleteConversationIndex(connection, conversationId)
            val searchable = messages.withIndex().filter { it.value.text.isNotBlank() }
            val rows = searchable.ifEmpty { listOf(IndexedValue(0, ChatMessage(text = ""))) }

            connection.prepareStatement(
                "INSERT INTO conversation_messages (conversation_id, message_index, from_user, text) " +
                    "VALUES (?, ?, ?, ?)",
            ).use { st ->
                for ((index, message) in rows) {
                    st.setString(1, conversationId)
                    st.setInt(2, index)
                    st.setInt(3, if (message.fromUser) 1 else 0)
                    st.setString(4, message.text)
                    st.addBatch()
                }
                st.executeBatch()
            }

            if (!ftsTableExists(connection)) return
            connection.prepareStatement(
                "INSERT INTO conversation_messages_fts (conversation_id, title, body) VALUES (?, ?, ?)",
            ).use { st ->
                for ((_, message) in rows) {
                    st.setString(1, conversationId)
                    st.setString(2, title)
                    st.setString(3, message.text)
                    st.addBatch()
                }
                st.executeBatch()
            }
        }

        private fun backfillConversationIndex(connection: Connection) {
            val conversations = connection.createStatement().use { st ->
                st.executeQuery("SELECT id, title, messages FROM conversations").use { rs ->
                    buildList {
                        while (rs.next()) {
                            add(Triple(rs.getString("id"), rs.getString("title").orEmpty(), rs.getString("messages")))
                        }
                    }
                }
            }
            for ((id, title, json) in conversations) {
                indexConversation(connection, id, title, parseMessages(json))
            }
        }

        private fun searchWithFts(
            connection: Connection,
            query: String,
            limit: Int,
            sinceMillis: Long?,
            excludeConversationId: String?,
        ): List<ConversationHit> {
            // One quoted phrase: FTS operators in the user's words stay literal text.
            val phrase = "\"" + query.replace("\"", "\"\"") + "\""
            val sql = buildString {
                append(
                    "SELECT conversation_messages_fts.conversation_id AS conversation_id, " +
                        "c.title AS title, c.updated_at AS updated_at, " +
                        "snippet(conversation_messages_fts, 2, '', '', '…', 24) AS snippet " +
                        "FROM conversation_messages_fts " +
                        "JOIN conversations c ON c.id = conversation_messages_fts.conversation_id " +
                        "WHERE conversation_messages_fts MATCH ?",
                )
                if (sinceMillis != null) append(" AND c.updated_at >= ?")
                if (excludeConversationId != null) {
                    append(" AND conversation_messages_fts.conversation_id <> ?")
                }
                append(" ORDER BY bm25(conversation_messages_fts), c.updated_at DESC LIMIT ?")
            }
            connection.prepareStatement(sql).use { st ->
                st.setString(1, phrase)
                var next = 2
                if (sinceMillis != null) st.setLong(next++, sinceMillis)
                if (excludeConversationId != null) st.setString(next++, excludeConversationId)
                // A conversation can match on several messages; fetch extra rows before deduping.
                st.setInt(next, limit * 5)
                return collectHits(st.executeQuery(), limit)
            }
        }

        private fun searchWithLike(
            connection: Connection,
            query: String,
            limit: Int,
            sinceMillis: Long?,
            excludeConversationId: String?,
        ): List<ConversationHit> {
            val pattern = "%${escapeLike(query)}%"
            val sql = buildString {
                append(
                    "SELECT m.conversation_id AS conversation_id, c.title AS title, " +
                        "c.updated_at AS updated_at, m.text AS text " +
                        "FROM conversation_messages m JOIN conversations c ON c.id = m.conversation_id " +
                        "WHERE (m.text LIKE ? ESCAPE '\\' OR c.title LIKE ? ESCAPE '\\')",
                )
                if (sinceMillis != null) append(" AND c.updated_at >= ?")
                if (excludeConversationId != null) append(" AND m.conversation_id <> ?")
                append(" ORDER BY c.updated_at DESC, m.id DESC LIMIT ?")
            }
            connection.prepareStatement(sql).use { st ->
                st.setString(1, pattern)
                st.setString(2, pattern)
                var next = 3
                if (sinceMillis != null) st.setLong(next++, sinceMillis)
                if (excludeConversationId != null) st.setString(next++, excludeConversationId)
                st.setInt(next, limit * 5)
                st.executeQuery().use { rs ->
                    val seen = HashSet<String>()
                    val hits = ArrayList<ConversationHit>(limit)
                    while (rs.next() && hits.size < limit) {
                        val id = rs.getString("conversation_id")
                        if (id == null || !seen.add(id)) continue
                        val title = rs.getString("title").orEmpty()
                        val body = rs.getString("text").orEmpty()
                        val source = if (body.contains(query, ignoreCase = true)) body else title
                        hits += ConversationHit(
                            conversationId = id,
                            title = title,
                            updatedAt = rs.getLong("updated_at"),
                            snippet = snippetAround(source, query),
                        )
                    }
                    return hits
                }
            }
        }

        private fun collectHits(rs: ResultSet, limit: Int): List<ConversationHit> {
            val seen = HashSet<String>()
            val hits = ArrayList<ConversationHit>(limit)
            while (rs.next() && hits.size < limit) {
                val id = rs.getString("conversation_id")
                if (id == null || !seen.add(id)) continue
                hits += ConversationHit(
                    conversationId = id,
                    title = rs.getString("title").orEmpty(),
                    updatedAt = rs.getLong("updated_at"),
                    snippet = clampSnippet(rs.getString("snippet").orEmpty()),
                )
            }
            return hits
        }

        private fun escapeLike(value: String): String =
            value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

        private fun snippetAround(text: String, query: String): String {
            val clean = text.replace(WHITESPACE, " ").trim()
            val index = clean.indexOf(query, ignoreCase = true)
            val start = if (index > 40) index - 40 else 0
            val end = minOf(clean.length, start + ConversationTools.SNIPPET_CHARS)
            val window = clean.substring(start, end)
            val prefix = if (start > 0) "…" else ""
            val suffix = if (end < clean.length) "…" else ""
            return clampSnippet(prefix + window + suffix)
        }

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
            } catch (
                // A failed migration must close the connection whatever it threw, then rethrow.
                @Suppress("TooGenericExceptionCaught") err: Throwable,
            ) {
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
            } catch (
                // A failed migration must roll back whatever it threw, then report with the cause.
                @Suppress("TooGenericExceptionCaught") err: Throwable,
            ) {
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
                ?: error("OpenCode session could not be created")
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
            ?: error("OpenCode session could not be created")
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
