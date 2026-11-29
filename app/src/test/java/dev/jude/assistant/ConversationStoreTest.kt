package dev.jude.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test


/**
 * The pruning rule without a context: which conversations a "New conversation" stub is. The store
 * walk itself (preferences, meta, draft lookup, backend delete) needs Android and is not covered.
 */
class ConversationStoreTest {

    private fun conversation(
        title: String = ConversationCodec.INITIAL_TITLE,
        messages: List<StoredMessage> = emptyList(),
    ) = Conversation(
        id = "conv-1",
        title = title,
        updatedAt = 1_000L,
        messages = messages,
    )

    @Test
    fun `a message-less initial-title conversation with no draft is untouched`() {
        assertTrue(ConversationStore.isUntouchedEmpty(conversation(), hasDraft = false))
    }

    @Test
    fun `a saved draft keeps an empty conversation`() {
        assertFalse(ConversationStore.isUntouchedEmpty(conversation(), hasDraft = true))
    }

    @Test
    fun `a named empty conversation is not pruned`() {
        assertFalse(
            ConversationStore.isUntouchedEmpty(
                conversation(title = "Garage door plan"),
                hasDraft = false,
            ),
        )
    }

    @Test
    fun `a conversation with messages is never pruned`() {
        assertFalse(
            ConversationStore.isUntouchedEmpty(
                conversation(messages = listOf(StoredMessage(true, "hello"))),
                hasDraft = false,
            ),
        )
    }

    @Test
    fun `the cap drops the oldest conversation, not the first stored`() {
        val existing = (1..ConversationCodec.MAX_CONVERSATIONS).map { index ->
            Conversation(
                id = "conv-$index",
                title = "Chat $index",
                updatedAt = index.toLong(),
                messages = emptyList(),
            ).let { if (index == 3) it.copy(updatedAt = 5_000L) else it }
        }

        // Insertion order is not update order: conv-3 was touched last, so conv-1 is oldest.
        assertEquals(listOf("conv-1"), ConversationStore.evictedIds(existing))
    }

    @Test
    fun `below the cap nothing is evicted`() {
        val existing = (1 until ConversationCodec.MAX_CONVERSATIONS).map { index ->
            Conversation(
                id = "conv-$index",
                title = "Chat",
                updatedAt = index.toLong(),
                messages = emptyList(),
            )
        }
        assertTrue(ConversationStore.evictedIds(existing).isEmpty())
    }

    @Test
    fun `many over the cap evicts the right number in update order`() {
        val existing = (1..(ConversationCodec.MAX_CONVERSATIONS + 2)).map { index ->
            Conversation(
                id = "conv-$index",
                title = "Chat",
                updatedAt = index.toLong(),
                messages = emptyList(),
            )
        }
        assertEquals(
            listOf("conv-1", "conv-2", "conv-3"),
            ConversationStore.evictedIds(existing),
        )
    }
}
