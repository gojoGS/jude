package dev.jude.assistant

import dev.jude.assistant.conversation.Conversation
import dev.jude.assistant.conversation.ConversationListModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test


class ConversationListModelTest {

    private fun conversation(id: String, title: String, updatedAt: Long) =
        Conversation(id = id, title = title, updatedAt = updatedAt, messages = emptyList())

    @Test
    fun `pinned conversations sort above newer unpinned ones`() {
        val entries = ConversationListModel.entries(
            conversations = listOf(
                conversation("a", "Older pinned", 1_000L),
                conversation("b", "Newest unpinned", 3_000L),
                conversation("c", "Newer pinned", 2_000L),
                conversation("d", "Older unpinned", 500L),
            ),
            pinned = setOf("a", "c"),
        )

        assertEquals(listOf("c", "a", "b", "d"), entries.map { it.conversation.id })
    }

    @Test
    fun `local title override wins over the stored title`() {
        val entries = ConversationListModel.entries(
            conversations = listOf(conversation("a", "OpenCode title", 1_000L)),
            titles = mapOf("a" to "My name"),
        )

        assertEquals("My name", entries.single().title)
        assertEquals(
            "OpenCode title",
            ConversationListModel.resolveTitle("OpenCode title", "  "),
        )
    }

    @Test
    fun `search matches title and subtitle ignoring case`() {
        val entries = ConversationListModel.entries(
            conversations = listOf(
                conversation("a", "Groceries", 2_000L),
                conversation("b", "Garage door", 1_000L),
            ),
            subtitle = { if (it.id == "a") "5 messages · 18:20" else "Empty · yesterday" },
        )

        assertEquals(listOf("a"), ConversationListModel.filter(entries, "gRoC").map { it.conversation.id })
        assertEquals(listOf("a"), ConversationListModel.filter(entries, "MESSAGES").map { it.conversation.id })
    }

    @Test
    fun `blank query restores every entry and no match is empty`() {
        val entries = ConversationListModel.entries(
            conversations = listOf(
                conversation("a", "Groceries", 2_000L),
                conversation("b", "Garage door", 1_000L),
            ),
            subtitle = { "1 message" },
        )

        assertEquals(entries, ConversationListModel.filter(entries, "  "))
        assertTrue(ConversationListModel.filter(entries, "dentist").isEmpty())
    }

    @Test
    fun `entries keep newest first inside each pin group`() {
        val entries = ConversationListModel.entries(
            conversations = listOf(
                conversation("a", "Pinned old", 100L),
                conversation("b", "Pinned new", 900L),
                conversation("c", "Unpinned old", 50L),
                conversation("d", "Unpinned new", 800L),
            ),
            pinned = setOf("a", "b"),
        )

        assertEquals(listOf("b", "a", "d", "c"), entries.map { it.conversation.id })
        assertTrue(entries[0].pinned)
        assertTrue(!entries[2].pinned)
    }
}
