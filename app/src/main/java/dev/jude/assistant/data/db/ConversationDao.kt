package dev.jude.assistant.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/**
 * Conversation metadata, selection, and aggregate reads.
 *
 * Every write is a targeted statement: a rename, pin, usage add, or touch changes one metadata
 * row. Transcript rows live in [MessageDao], which is joined into [ConversationWithMessages] by
 * Room's `@Relation`. Multi-statement operations live in the repository inside `withTransaction`.
 */
@Dao
interface ConversationDao {

    // ------------------------------------------------------------- reads

    @Transaction
    @Query("SELECT * FROM conversations ORDER BY updated_at DESC, rowid DESC")
    suspend fun loadAll(): List<ConversationWithMessages>

    @Transaction
    @Query("SELECT * FROM conversations ORDER BY updated_at DESC, rowid DESC")
    fun observeAll(): Flow<List<ConversationWithMessages>>

    /**
     * The chats list: metadata plus counts, without joining a single message row.
     *
     * Counts are the two the list draws — every row, and the turns that make up "3 messages".
     * Chips are rows too, so they are excluded from the turn count exactly as the list excluded
     * them from `conversation.messages.count { it.chip == null }`.
     */
    @Query(
        """
        SELECT c.*,
            (SELECT COUNT(*) FROM messages m WHERE m.conversation_id = c.id) AS row_count,
            (
                SELECT COUNT(*) FROM messages m
                WHERE m.conversation_id = c.id AND m.chip_text IS NULL
            ) AS turn_count
        FROM conversations c
        ORDER BY c.updated_at DESC, c.rowid DESC
        """,
    )
    fun observeSummaries(): Flow<List<ConversationSummaryRow>>

    @Transaction
    @Query("SELECT * FROM conversations WHERE id = :id")
    suspend fun load(id: String): ConversationWithMessages?

    @Transaction
    @Query("SELECT * FROM conversations WHERE id = :id")
    fun observe(id: String): Flow<ConversationWithMessages?>

    /**
     * The selected conversation, falling back to the newest one when the selection row is empty
     * or points at a thread that is gone. Referencing `app_state` makes Room re-run this query
     * whenever the selection changes.
     */
    @Transaction
    @Query(
        """
        SELECT * FROM conversations
        WHERE id = COALESCE(
            (SELECT active_conversation_id FROM app_state WHERE id = 0),
            (SELECT id FROM conversations ORDER BY updated_at DESC, rowid DESC LIMIT 1)
        )
        LIMIT 1
        """,
    )
    fun observeActive(): Flow<ConversationWithMessages?>

    @Query("SELECT COUNT(*) FROM conversations")
    suspend fun count(): Int

    @Query("SELECT id FROM conversations ORDER BY updated_at DESC, rowid DESC")
    suspend fun idsNewestFirst(): List<String>

    @Query("SELECT active_conversation_id FROM app_state WHERE id = 0")
    suspend fun activeId(): String?

    @Query("SELECT EXISTS(SELECT 1 FROM conversations WHERE id = :id)")
    suspend fun exists(id: String): Boolean

    // ------------------------------------------------------------- writes

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertConversation(conversation: ConversationEntity)

    /**
     * Rewrites metadata in place. An UPDATE is deliberate: REPLACE would delete the parent row
     * and cascade the transcript away.
     */
    @Update
    suspend fun updateConversation(conversation: ConversationEntity)

    @Query("DELETE FROM conversations WHERE id = :id")
    suspend fun deleteConversation(id: String)

    @Query("UPDATE conversations SET updated_at = :at WHERE id = :id")
    suspend fun touch(id: String, at: Long)

    @Query("UPDATE conversations SET title = :title, updated_at = :at WHERE id = :id")
    suspend fun setTitle(id: String, title: String, at: Long)

    @Query("UPDATE conversations SET title_override = :title WHERE id = :id")
    suspend fun setTitleOverride(id: String, title: String?)

    @Query("UPDATE conversations SET pinned = :pinned WHERE id = :id")
    suspend fun setPinned(id: String, pinned: Boolean)

    @Query(
        """
        UPDATE conversations
        SET cost_usd = cost_usd + :costUsd,
            input_tokens = input_tokens + :inputTokens,
            output_tokens = output_tokens + :outputTokens,
            cached_input_tokens = cached_input_tokens + :cachedInputTokens
        WHERE id = :id
        """,
    )
    suspend fun addUsage(
        id: String,
        costUsd: Double,
        inputTokens: Long,
        outputTokens: Long,
        cachedInputTokens: Long,
    )

    // ------------------------------------------------------------- selection

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putAppState(state: AppStateEntity)

    @Query("UPDATE app_state SET active_conversation_id = :id WHERE id = 0")
    suspend fun setActive(id: String?)
}
