package dev.jude.assistant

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
}
