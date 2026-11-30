package dev.jude.assistant

import dev.jude.assistant.conversation.ConversationListModel
import dev.jude.assistant.conversation.ConversationSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test


class ConversationListModelTest {

    private fun summary(
        id: String,
        title: String,
        updatedAt: Long,
        turnCount: Int = 0,
    ) = ConversationSummary(
        id = id,
        title = title,
        titleOverride = null,
        updatedAt = updatedAt,
        pinned = false,
        rowCount = turnCount,
        turnCount = turnCount,
    )

    @Test
    fun `pinned conversations sort above newer unpinned ones`() {
        val entries = ConversationListModel.entries(
            summaries = listOf(
                summary("a", "Older pinned", 1_000L),
                summary("b", "Newest unpinned", 3_000L),
                summary("c", "Newer pinned", 2_000L),
                summary("d", "Older unpinned", 500L),
            ),
            pinned = setOf("a", "c"),
        )

        assertEquals(listOf("c", "a", "b", "d"), entries.map { it.id })
    }

    @Test
    fun `local title override wins over the stored title`() {
        val entries = ConversationListModel.entries(
            summaries = listOf(summary("a", "OpenCode title", 1_000L)),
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
            summaries = listOf(
                summary("a", "Groceries", 2_000L, turnCount = 5),
                summary("b", "Garage door", 1_000L),
            ),
            subtitle = { if (it.id == "a") "5 messages · 18:20" else "Empty · yesterday" },
        )

        assertEquals(listOf("a"), ConversationListModel.filter(entries, "gRoC").map { it.id })
        assertEquals(listOf("a"), ConversationListModel.filter(entries, "MESSAGES").map { it.id })
    }

    @Test
    fun `blank query restores every entry and no match is empty`() {
        val entries = ConversationListModel.entries(
            summaries = listOf(
                summary("a", "Groceries", 2_000L),
                summary("b", "Garage door", 1_000L),
            ),
            subtitle = { "1 message" },
        )

        assertEquals(entries, ConversationListModel.filter(entries, "  "))
        assertTrue(ConversationListModel.filter(entries, "dentist").isEmpty())
    }

    @Test
    fun `entries keep newest first inside each pin group`() {
        val entries = ConversationListModel.entries(
            summaries = listOf(
                summary("a", "Pinned old", 100L),
                summary("b", "Pinned new", 900L),
                summary("c", "Unpinned old", 50L),
                summary("d", "Unpinned new", 800L),
            ),
            pinned = setOf("a", "b"),
        )

        assertEquals(listOf("b", "a", "d", "c"), entries.map { it.id })
        assertTrue(entries[0].pinned)
        assertTrue(!entries[2].pinned)
    }

    @Test
    fun `a row rename overrides the stored title`() {
        val entries = ConversationListModel.entries(
            summaries = listOf(
                summary("a", "OpenCode title", 1_000L).copy(titleOverride = "Local name"),
            ),
        )

        assertEquals("Local name", entries.single().title)
        assertEquals(1_000L, entries.single().updatedAt)
    }
}
