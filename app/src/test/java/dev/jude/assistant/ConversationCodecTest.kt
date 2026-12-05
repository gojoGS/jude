package dev.jude.assistant

import dev.jude.assistant.conversation.ActionDetail
import dev.jude.assistant.conversation.AttachmentMeta
import dev.jude.assistant.conversation.Conversation
import dev.jude.assistant.conversation.ConversationCodec
import dev.jude.assistant.conversation.DetailFact
import dev.jude.assistant.conversation.StoredChip
import dev.jude.assistant.conversation.StoredMessage
import dev.jude.contracts.Card
import dev.jude.contracts.CardItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test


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
                    cards = listOf(
                        Card(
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
            ),
        )

        assertEquals(original, ConversationCodec.decode(ConversationCodec.encode(original)))
    }

    @Test
    fun `round trip keeps a file card's attachment id and type`() {
        val attachmentId = "a".repeat(64)
        val original = Conversation(
            id = "conv-file",
            title = "Tickets",
            updatedAt = 1_700_000_000_000L,
            messages = listOf(
                StoredMessage(
                    fromUser = false,
                    text = "The ticket is ready.",
                    cards = listOf(
                        Card(
                            kind = Card.FILE,
                            items = listOf(
                                CardItem(
                                    title = "ticket.pdf",
                                    attachmentId = attachmentId,
                                    mime = "application/pdf",
                                    size = 2_048L,
                                ),
                            ),
                        ),
                    ),
                ),
            ),
        )

        val decoded = ConversationCodec.decode(ConversationCodec.encode(original))

        val row = decoded?.messages?.single()?.cards?.single()?.items?.single()
        assertEquals(attachmentId, row?.attachmentId)
        assertEquals("application/pdf", row?.mime)
        assertEquals(2_048L, row?.size)
        assertEquals(original, decoded)
    }

    @Test
    fun `round trip keeps two file cards from one reply`() {
        val original = Conversation(
            id = "conv-files",
            title = "Invoices",
            updatedAt = 1_700_000_000_000L,
            messages = listOf(
                StoredMessage(
                    fromUser = false,
                    text = "Both invoices are ready.",
                    cards = listOf(
                        Card(
                            kind = Card.FILE,
                            items = listOf(
                                CardItem(title = "first.pdf", attachmentId = "a".repeat(64)),
                            ),
                        ),
                        Card(
                            kind = Card.FILE,
                            items = listOf(
                                CardItem(title = "second.pdf", attachmentId = "b".repeat(64)),
                            ),
                        ),
                    ),
                ),
            ),
        )

        val decoded = ConversationCodec.decode(ConversationCodec.encode(original))

        assertEquals(original, decoded)
        assertEquals(
            listOf("a".repeat(64), "b".repeat(64)),
            decoded?.messages?.single()?.cards?.map { it.items.single().attachmentId },
        )
    }

    @Test
    fun `a card without rows is dropped instead of drawing empty`() {
        val raw = """
            {"id":"conv-x","title":"x","updatedAt":1,"messages":[
              {"fromUser":false,"text":"hi","card":{"kind":"timer","items":[]}}
            ]}
        """.trimIndent()

        val decoded = ConversationCodec.decode(raw)!!
        assertTrue(decoded.messages.single().cards.isEmpty())
        assertEquals("hi", decoded.messages.single().text)
    }

    @Test
    fun `the push payload keeps the newest 200 entries`() {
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
    fun `decode keeps every stored entry because depth is the backend's rule`() {
        val messages = (0 until 260).joinToString(",") {
            """{"fromUser":false,"text":"m$it"}"""
        }
        val raw = """{"id":"conv-a","title":"Old","updatedAt":5,"messages":[$messages]}"""

        val decoded = ConversationCodec.decode(raw)

        assertEquals(260, decoded?.messages?.size)
        assertEquals("m0", decoded?.messages?.first()?.text)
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
