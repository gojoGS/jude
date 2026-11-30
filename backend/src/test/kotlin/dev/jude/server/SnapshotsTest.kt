package dev.jude.server

import dev.jude.contracts.ChatMessage
import dev.jude.contracts.ConversationSnapshot
import dev.jude.contracts.SnapshotLimits
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The backend is the only place transcript depth is decided.
 *
 * Every write path — a snapshot push and a backup restore — goes through [normalizeSnapshot], so
 * these assertions are the rule the phone mirrors instead of trimming its own rows.
 */
class SnapshotsTest {

    private fun deepSnapshot(count: Int) = ConversationSnapshot(
        title = "Long",
        updatedAt = 2_000,
        messages = (0 until count).map { index ->
            ChatMessage(fromUser = index % 2 == 0, text = "m$index")
        },
    )

    @Test
    fun `a transcript deeper than the limit keeps the newest turns`() {
        val normalized = normalizeSnapshot(deepSnapshot(260))

        assertEquals(SnapshotLimits.MAX_MESSAGES, normalized.messages.size)
        assertEquals("m60", normalized.messages.first().text)
        assertEquals("m259", normalized.messages.last().text)
    }

    @Test
    fun `a transcript under the limit is stored whole`() {
        val normalized = normalizeSnapshot(deepSnapshot(3))

        assertEquals(listOf("m0", "m1", "m2"), normalized.messages.map { it.text })
    }

    @Test
    fun `the title is bounded on the way in`() {
        val normalized = normalizeSnapshot(
            ConversationSnapshot(
                title = "x".repeat(SnapshotLimits.BACKEND_TITLE_CHARS + 40),
                updatedAt = 1_000,
                messages = emptyList(),
            ),
        )

        assertEquals(SnapshotLimits.BACKEND_TITLE_CHARS, normalized.title.length)
    }
}
