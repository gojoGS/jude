package dev.jude.server

import dev.jude.contracts.Card
import dev.jude.contracts.CardItem
import dev.jude.contracts.ChatMessage
import dev.jude.contracts.UsageStats
import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TurnArchiveTest {

    @Test
    fun `a completed reply is inserted after its user turn and is not appended twice`() = runTest {
        val dir = Files.createTempDirectory("jude-turn-archive")
        Database.open(dir.resolve("state.db")).use { database ->
            database.putSnapshot(
                "c1",
                Database.Snapshot(
                    title = "Bills",
                    updatedAt = 1_000,
                    messages = listOf(
                        ChatMessage(fromUser = true, text = "check my mail", requestId = "req-1"),
                        ChatMessage(fromUser = false, text = "older answer"),
                    ),
                ),
            )

            archiveTurn(
                database = database,
                conversationId = "c1",
                requestId = "req-1",
                userText = "check my mail",
                reply = "The bill is due Friday.",
                cards = listOf(Card(kind = Card.ACTION, title = "Bill")),
                usage = UsageStats(inputTokens = 10, outputTokens = 5),
            )

            val first = database.listConversations().first { it.id == "c1" }
            assertEquals(3, first.messages.size)
            assertEquals("The bill is due Friday.", first.messages[1].text)
            assertEquals("req-1", first.messages[1].requestId)
            assertEquals(1, first.messages[1].cards.size)
            assertTrue(first.updatedAt > 1_000)

            archiveTurn(
                database = database,
                conversationId = "c1",
                requestId = "req-1",
                userText = "check my mail",
                reply = "The bill is due Friday.",
                cards = emptyList(),
                usage = null,
            )

            val second = database.listConversations().first { it.id == "c1" }
            assertEquals(3, second.messages.size, "a repeated archive must not duplicate the reply")
        }
    }

    @Test
    fun `a reply whose user turn never reached the backend creates both turns`() = runTest {
        val dir = Files.createTempDirectory("jude-turn-archive-orphan")
        Database.open(dir.resolve("state.db")).use { database ->
            archiveTurn(
                database = database,
                conversationId = "c2",
                requestId = "req-2",
                userText = "and the other bill?",
                reply = "Paid on the 3rd.",
                cards = emptyList(),
                usage = null,
            )

            val conversation = database.listConversations().first { it.id == "c2" }
            assertEquals(2, conversation.messages.size)
            assertEquals("and the other bill?", conversation.messages[0].text)
            assertEquals("req-2", conversation.messages[0].requestId)
            assertEquals("Paid on the 3rd.", conversation.messages[1].text)
            assertEquals("req-2", conversation.messages[1].requestId)
        }
    }

    @Test
    fun `a reply the phone already pushed without a request id is not duplicated`() = runTest {
        val dir = Files.createTempDirectory("jude-turn-archive-pushed")
        Database.open(dir.resolve("state.db")).use { database ->
            database.putSnapshot(
                "c4",
                Database.Snapshot(
                    title = "Bills",
                    updatedAt = 2_000,
                    messages = listOf(
                        ChatMessage(fromUser = true, text = "check my mail", requestId = "req-4"),
                        ChatMessage(fromUser = false, text = "The bill is due Friday."),
                    ),
                ),
            )

            archiveTurn(
                database = database,
                conversationId = "c4",
                requestId = "req-4",
                userText = "check my mail",
                reply = "The bill is due Friday.",
                cards = emptyList(),
                usage = null,
            )

            assertEquals(2, database.listConversations().first { it.id == "c4" }.messages.size)
        }
    }

    @Test
    fun `a blank request id or empty reply is ignored`() = runTest {
        val dir = Files.createTempDirectory("jude-turn-archive-skip")
        Database.open(dir.resolve("state.db")).use { database ->
            archiveTurn(database, "c3", "", "hi", "hello", emptyList(), null)
            archiveTurn(database, "c3", "req-3", "hi", "", emptyList(), null)

            assertTrue(database.listConversations().isEmpty())
        }
    }
}
