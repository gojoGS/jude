package dev.jude.assistant.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update

/**
 * Transcript-row queries and writes.
 *
 * Kept apart from [ConversationDao] because the two aggregates change independently: a turn
 * appends or rewrites one row, while a conversation rename touches only metadata. Every statement
 * here is targeted; position shifts are reserved for the insert-before-trailing-chips case.
 */
@Dao
interface MessageDao {

    @Insert
    suspend fun insertMessage(message: MessageEntity): Long

    @Insert
    suspend fun insertMessages(messages: List<MessageEntity>)

    @Update
    suspend fun updateMessage(message: MessageEntity)

    @Query("SELECT * FROM messages WHERE conversation_id = :conversationId ORDER BY position, row_id")
    suspend fun messages(conversationId: String): List<MessageEntity>

    @Query("SELECT COALESCE(MAX(position), -1) FROM messages WHERE conversation_id = :conversationId")
    suspend fun maxPosition(conversationId: String): Long

    @Query("DELETE FROM messages WHERE conversation_id = :conversationId")
    suspend fun deleteMessages(conversationId: String)

    /** Keeps the newest [keep] rows and drops the rest, matching the transcript cap. */
    @Query(
        """
        DELETE FROM messages WHERE conversation_id = :conversationId AND row_id NOT IN (
            SELECT row_id FROM messages
            WHERE conversation_id = :conversationId
            ORDER BY position DESC, row_id DESC
            LIMIT :keep
        )
        """,
    )
    suspend fun trim(conversationId: String, keep: Int)

    @Query(
        """
        UPDATE messages SET position = position + 1
        WHERE conversation_id = :conversationId AND position >= :from
        """,
    )
    suspend fun shiftFrom(conversationId: String, from: Long)

    @Query(
        """
        UPDATE messages SET delivery = :delivery, delivery_error = :error
        WHERE conversation_id = :conversationId AND request_id = :requestId AND from_user = 1
        """,
    )
    suspend fun updateDelivery(
        conversationId: String,
        requestId: String,
        delivery: String?,
        error: String?,
    ): Int

    /**
     * Records the upload id on the newest user attachment that has none. A scalar subquery keeps
     * this one statement instead of a read-then-write round trip.
     */
    @Query(
        """
        UPDATE messages SET attachment_id = :attachmentId
        WHERE row_id = (
            SELECT row_id FROM messages
            WHERE conversation_id = :conversationId
              AND from_user = 1
              AND attachment_name IS NOT NULL
              AND attachment_id IS NULL
            ORDER BY position DESC, row_id DESC
            LIMIT 1
        )
        """,
    )
    suspend fun setAttachmentId(conversationId: String, attachmentId: String): Int
}
