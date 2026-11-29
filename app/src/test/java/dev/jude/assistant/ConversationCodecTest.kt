package dev.jude.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import dev.jude.contracts.Card
import dev.jude.contracts.CardItem


class ConversationCodecTest {

    @Test
    fun `round trip keeps text attachment chip and detail`() {
        val original = Conversation(
            id = "conv-a",
            title = "Groceries",
            updatedAt = 1_700_000_000_000L,
            messages = listOf(
                StoredMessage(
                    fromUser = true,
                    text = "buy milk",
                    attachment = AttachmentMeta("list.txt", "text/plain", 42L, "sha-1"),
                ),
                StoredMessage(
                    fromUser = false,
                    text = "",
                    chip = StoredChip(
                        text = "Sent SMS",
                        ok = true,
                        detail = ActionDetail(
                            kind = "sms",
                            summary = "Sent one message",
                            fields = listOf(DetailFact("To", "+36301234567")),
                            note = "carrier confirmed",
                        ),
                    ),
                ),
                StoredMessage(fromUser = false, text = "done"),
                StoredMessage(
                    fromUser = false,
                    text = "",
                    chip = StoredChip(
                        text = "From \u201cKitchen\u201d \u00b7 14 Nov",
                        ok = true,
                        conversationId = "conv-c",
                    ),
                ),
            ),
        )

        assertEquals(original, ConversationCodec.decode(ConversationCodec.encode(original)))
    }

    @Test
    fun `round trip keeps a structured card with its rows`() {
        val original = Conversation(
            id = "conv-card",
            title = "Today",
            updatedAt = 1_700_000_000_000L,
            messages = listOf(
                StoredMessage(
                    fromUser = false,
                    text = "Two events today.",
                    card = Card(
                        kind = Card.EVENTS,
                        items = listOf(
                            CardItem(
                                title = "Dentist",
                                detail = "Clinic",
                                startsAt = 1_700_000_000_000L,
                                endsAt = 1_700_000_360_000L,
                            ),
                            CardItem(title = "Call", done = true),
                        ),
                    ),
                ),
            ),
        )

        assertEquals(original, ConversationCodec.decode(ConversationCodec.encode(original)))
    }

    @Test
    fun `a card without rows is dropped instead of drawing empty`() {
        val raw = """
            {"id":"conv-x","title":"x","updatedAt":1,"messages":[
              {"fromUser":false,"text":"hi","card":{"kind":"timer","items":[]}}
            ]}
        """.trimIndent()

        val decoded = ConversationCodec.decode(raw)!!
        assertNull(decoded.messages.single().card)
        assertEquals("hi", decoded.messages.single().text)
    }

    @Test
    fun `legacy array splits into one key per conversation`() {
        val legacy = """
            [
              {"id":"conv-a","title":"Alpha","updatedAt":10,"messages":[
                {"fromUser":true,"text":"hi"}
              ]},
              {"id":"conv-b","title":"Beta","updatedAt":20,"messages":[]}
            ]
        """.trimIndent()

        val split = ConversationCodec.splitLegacy(legacy, "conv-b")

        assertEquals(setOf("conv_conv-a", "conv_conv-b"), split.conversations.keys)
        assertEquals("conv-b", split.activeId)
        val alpha = ConversationCodec.decode(split.conversations["conv_conv-a"])
        assertEquals("Alpha", alpha?.title)
        assertEquals("hi", alpha?.messages?.single()?.text)
    }

    @Test
    fun `legacy split falls back to the first conversation for a stale active id`() {
        val legacy = """
            [
              {"id":"conv-a","title":"Alpha","updatedAt":10,"messages":[]},
              {"id":"conv-b","title":"Beta","updatedAt":20,"messages":[]}
            ]
        """.trimIndent()

        assertEquals("conv-a", ConversationCodec.splitLegacy(legacy, "gone").activeId)
    }

    @Test
    fun `second migration is a no-op once the legacy key is gone`() {
        val legacy = """
            [
              {"id":"conv-a","title":"Alpha","updatedAt":10,"messages":[]},
              {"id":"conv-b","title":"Beta","updatedAt":20,"messages":[]}
            ]
        """.trimIndent()

        val first = ConversationCodec.planLegacyMigration(
            mapOf("conversations" to legacy, "active_id" to "conv-b"),
        )
        requireNotNull(first)
        assertEquals(setOf("conv_conv-a", "conv_conv-b"), first.conversations.keys)

        // What the store leaves behind: per-conversation values, active id, no legacy array.
        val after = first.conversations + mapOf("active_id" to first.activeId)
        assertNull(ConversationCodec.planLegacyMigration(after))
        assertNull(ConversationCodec.planLegacyMigration(emptyMap()))
    }

    @Test
    fun `message cap keeps the newest 200 entries`() {
        val messages = (0 until 205).map { index ->
            StoredMessage(fromUser = index % 2 == 0, text = "m$index")
        }
        val conversation = Conversation("conv-a", "Long", 1L, messages)

        val decoded = ConversationCodec.decode(ConversationCodec.encode(conversation))

        assertEquals(200, decoded?.messages?.size)
        assertEquals("m5", decoded?.messages?.first()?.text)
        assertEquals("m204", decoded?.messages?.last()?.text)
    }

    @Test
    fun `decode also caps a legacy value that exceeded the message cap`() {
        val messages = (0 until 260).joinToString(",") {
            """{"fromUser":false,"text":"m$it"}"""
        }
        val raw = """{"id":"conv-a","title":"Old","updatedAt":5,"messages":[$messages]}"""

        val decoded = ConversationCodec.decode(raw)

        assertEquals(200, decoded?.messages?.size)
        assertEquals("m60", decoded?.messages?.first()?.text)
    }

    @Test
    fun `title cap is 52 characters plus an ellipsis`() {
        val words = "the quick brown fox jumps over the lazy dog and keeps running past the fence"

        val title = ConversationCodec.titleFor(words)

        assertTrue(title.endsWith("…"))
        assertEquals(ConversationCodec.MAX_TITLE_CHARS + 1, title.length)
        assertEquals(words.take(ConversationCodec.MAX_TITLE_CHARS).trimEnd() + "…", title)
        assertEquals("short title", ConversationCodec.titleFor("  short   title "))
    }

    @Test
    fun `remote payload uses the backend snapshot shape and drops session-only entries`() {
        val raw = """
            {"conversations":[
              {"id":"conv-a","title":"Alpha","updatedAt":10,"messages":[
                {"fromUser":true,"text":"hi"}
              ]},
              {"id":"conv-b","title":"Beta","updatedAt":0,"messages":[]}
            ]}
        """.trimIndent()

        val remote = ConversationCodec.decodeRemote(raw)

        assertEquals(listOf("conv-a"), remote.map { it.id })
    }

    @Test
    fun `malformed values yield no conversation instead of crashing`() {
        assertNull(ConversationCodec.decode("{not json"))
        assertTrue(ConversationCodec.parseLegacy("[nope").isEmpty())
        assertTrue(ConversationCodec.decodeRemote(null).isEmpty())
    }
}
