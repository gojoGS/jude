package dev.jude.assistant.data

import dev.jude.assistant.conversation.Conversation
import dev.jude.assistant.conversation.StoredMessage
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationPolicyTest {

    private fun conversation(
        id: String,
        updatedAt: Long = 0L,
        messages: List<StoredMessage> = emptyList(),
        title: String = ConversationPolicy.INITIAL_TITLE,
        titleOverride: String? = null,
        pinned: Boolean = false,
    ) = Conversation(
        id = id,
        title = title,
        updatedAt = updatedAt,
        messages = messages,
        titleOverride = titleOverride,
        pinned = pinned,
    )

    @Test
    fun `only a thread with no history and no intent is an untouched empty`() {
        val turn = listOf(StoredMessage(fromUser = true, text = "hello"))

        assertTrue(ConversationPolicy.isUntouchedEmpty(conversation("a"), hasDraft = false))
        assertFalse(
            ConversationPolicy.isUntouchedEmpty(
                conversation("a", messages = turn),
                hasDraft = false,
            ),
        )
        assertFalse(
            ConversationPolicy.isUntouchedEmpty(
                conversation("a", title = "Renamed remotely"),
                hasDraft = false,
            ),
        )
        assertFalse(
            ConversationPolicy.isUntouchedEmpty(
                conversation("a", titleOverride = "My name"),
                hasDraft = false,
            ),
        )
        assertFalse(
            ConversationPolicy.isUntouchedEmpty(conversation("a", pinned = true), hasDraft = false),
        )
        assertFalse(ConversationPolicy.isUntouchedEmpty(conversation("a"), hasDraft = true))
    }
}
