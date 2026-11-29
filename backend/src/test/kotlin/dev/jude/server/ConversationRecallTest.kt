package dev.jude.server

import dev.jude.contracts.ChatMessage
import dev.jude.contracts.ConversationTools
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ConversationRecallTest {
    private fun withDatabase(block: suspend (Database) -> Unit) = runTest {
        val dir = Files.createTempDirectory("jude-recall-test")
        val database = Database.open(dir.resolve("state.db"))
        try {
            block(database)
        } finally {
            database.close()
        }
    }

    private fun snapshot(title: String, updatedAt: Long, vararg messages: ChatMessage) =
        Database.Snapshot(title, updatedAt, messages.toList())

    private fun user(text: String) = ChatMessage(fromUser = true, text = text)

    private fun args(vararg values: Pair<String, Any>) = buildJsonObject {
        for ((key, value) in values) {
            when (value) {
                is Int -> put(key, value)
                else -> put(key, value.toString())
            }
        }
    }

    private fun legacyFixture(path: Path, conversations: List<Triple<String, String, String>>) {
        DriverManager.getConnection("jdbc:sqlite:$path").use { conn ->
            conn.createStatement().use { st ->
                st.execute(
                    """
                    CREATE TABLE conversations (
                        id          TEXT PRIMARY KEY,
                        session_id  TEXT,
                        title       TEXT NOT NULL DEFAULT '',
                        updated_at  INTEGER NOT NULL DEFAULT 0,
                        messages    TEXT NOT NULL DEFAULT '[]',
                        created_at  TEXT NOT NULL
                    )
                    """.trimIndent(),
                )
                st.execute("PRAGMA user_version = 4")
            }
            conn.prepareStatement(
                "INSERT INTO conversations (id, title, updated_at, messages, created_at) VALUES (?, ?, ?, ?, ?)",
            ).use { st ->
                conversations.forEachIndexed { index, (id, title, messages) ->
                    st.setString(1, id)
                    st.setString(2, title)
                    st.setLong(3, 1_700_000_000_000L + index)
                    st.setString(4, messages)
                    st.setString(5, "2026-01-01T00:00:00Z")
                    st.executeUpdate()
                }
            }
        }
    }

    @Test
    fun `migration backfills old conversations from their messages json`() = runTest {
        val path = Files.createTempDirectory("jude-recall-migrate").resolve("state.db")
        legacyFixture(
            path,
            listOf(
                Triple(
                    "old-1",
                    "Kitchen talk",
                    """[{"fromUser":true,"text":"we agreed on the second quote"},{"fromUser":false,"text":"noted"}]""",
                ),
                Triple("old-2", "Car service", """[{"fromUser":true,"text":"the garage is booked"}]"""),
            ),
        )

        Database.open(path).use { database ->
            assertEquals(Database.SCHEMA_VERSION, database.schemaVersion())

            val byText = database.searchConversations("second quote", 5, null)
            assertEquals(listOf("old-1"), byText.map { it.conversationId })
            assertEquals("Kitchen talk", byText.single().title)

            val byTitle = database.searchConversations("garage", 5, null)
            assertEquals(listOf("old-2"), byTitle.map { it.conversationId })
        }
    }

    @Test
    fun `search matches message text and title`() = withDatabase { database ->
        database.putSnapshot(
            "c1",
            snapshot("Kitchen renovation", 1_000, user("We will take the second quote."), ChatMessage(text = "Noted.")),
        )
        database.putSnapshot(
            "c2",
            snapshot("Car service", 2_000, user("The garage is booked.")),
        )

        assertEquals(listOf("c1"), database.searchConversations("second quote", 5, null).map { it.conversationId })
        // "service" appears only in the title of c2.
        assertEquals(listOf("c2"), database.searchConversations("service", 5, null).map { it.conversationId })
    }

    @Test
    fun `limit caps the hits and each conversation appears once`() = withDatabase { database ->
        repeat(6) { index ->
            database.putSnapshot(
                "c$index",
                snapshot(
                    "Thread $index",
                    1_000L + index,
                    user("alpha decision $index"),
                    user("alpha follow-up $index"),
                ),
            )
        }

        val hits = database.searchConversations("alpha", 2, null)
        assertEquals(2, hits.size)
        assertEquals(2, hits.map { it.conversationId }.toSet().size)
    }

    @Test
    fun `delete removes the conversation from the index`() = withDatabase { database ->
        database.putSnapshot("c1", snapshot("Kitchen", 1_000, user("second quote")))
        assertEquals(1, database.searchConversations("second", 5, null).size)

        database.deleteConversation("c1")

        assertTrue(database.searchConversations("second", 5, null).isEmpty())
    }

    @Test
    fun `a newer snapshot replaces the indexed messages`() = withDatabase { database ->
        database.putSnapshot("c1", snapshot("Kitchen", 1_000, user("we liked the oak worktop")))
        assertEquals(1, database.searchConversations("oak", 5, null).size)

        database.putSnapshot("c1", snapshot("Kitchen", 2_000, user("we changed to a stone worktop")))

        assertTrue(database.searchConversations("oak", 5, null).isEmpty())
        assertEquals(1, database.searchConversations("stone", 5, null).size)
    }

    @Test
    fun `snippets stay short even for a very long message`() = withDatabase { database ->
        val long = "filler ".repeat(400) + " the needle is here " + "tail ".repeat(400)
        database.putSnapshot("c1", snapshot("Long", 1_000, user(long)))

        val hit = database.searchConversations("needle", 5, null).single()

        assertTrue(hit.snippet.contains("needle"), hit.snippet)
        assertTrue(hit.snippet.length <= ConversationTools.SNIPPET_CHARS, "snippet was ${hit.snippet.length}")
    }

    @Test
    fun `FTS syntax characters in the query are treated as text`() = withDatabase { database ->
        database.putSnapshot(
            "c1",
            snapshot("Kitchen", 1_000, user("""We agreed on the second "kitchen" quote."""), user("50% * 2")),
        )
        val service = ConversationService(database)

        val quoted = service.call("conversation_search", args("query" to """second "kitchen" quote"""))
        assertTrue(quoted.ok, quoted.message)
        assertEquals(1, quoted.data!!.jsonArray.size)

        // A lone quote and FTS operators must not become a syntax error.
        for (query in listOf("\"", "NEAR(", "50% * 2", "-minus")) {
            val outcome = service.call("conversation_search", args("query" to query))
            assertTrue(outcome.ok, "query $query failed: ${outcome.message}")
        }
    }

    @Test
    fun `blank query is a clear tool error`() = withDatabase { database ->
        val service = ConversationService(database)

        for (query in listOf("", "   ")) {
            val outcome = service.call("conversation_search", args("query" to query))
            assertFalse(outcome.ok)
            assertTrue(outcome.message.contains("must not be blank"), outcome.message)
        }

        val missing = service.call("conversation_search", JsonObject(emptyMap()))
        assertFalse(missing.ok)
        assertTrue(missing.message.contains("must not be blank"), missing.message)
    }

    @Test
    fun `tool result carries id, title, date, and one short snippet`() = withDatabase { database ->
        database.putSnapshot(
            "c1",
            snapshot("Kitchen", 1_700_000_000_000, user("we will take the second quote")),
        )
        val service = ConversationService(database)

        val outcome = service.call("conversation_search", args("query" to "second quote"))
        assertTrue(outcome.ok, outcome.message)
        val hit = outcome.data!!.jsonArray.single().jsonObject
        assertEquals("c1", hit["conversationId"]!!.jsonPrimitive.content)
        assertEquals("Kitchen", hit["title"]!!.jsonPrimitive.content)
        assertEquals("2023-11-14T22:13:20Z", hit["updatedAt"]!!.jsonPrimitive.content)
        assertTrue(hit["snippet"]!!.jsonPrimitive.content.length <= ConversationTools.SNIPPET_CHARS)
    }

    @Test
    fun `sinceIso filters older conversations and invalid dates are rejected`() = withDatabase { database ->
        database.putSnapshot("old", snapshot("Old", 1_000, user("kitchen quote")))
        database.putSnapshot("new", snapshot("New", 1_700_000_000_000, user("kitchen quote")))
        val service = ConversationService(database)

        val recent = service.call(
            "conversation_search",
            args("query" to "kitchen", "sinceIso" to "2023-01-01T00:00:00Z"),
        )
        assertTrue(recent.ok, recent.message)
        assertEquals(listOf("new"), recent.data!!.jsonArray.map { it.jsonObject["conversationId"]!!.jsonPrimitive.content })

        val dated = service.call(
            "conversation_search",
            args("query" to "kitchen", "sinceIso" to "1950-01-01"),
        )
        assertTrue(dated.ok, dated.message)
        assertEquals(2, dated.data!!.jsonArray.size)

        val invalid = service.call(
            "conversation_search",
            args("query" to "kitchen", "sinceIso" to "last tuesday"),
        )
        assertFalse(invalid.ok)
        assertTrue(invalid.message.contains("ISO"), invalid.message)
    }

    @Test
    fun `limit outside one to five is rejected`() = withDatabase { database ->
        val service = ConversationService(database)
        for (limit in listOf(0, 6)) {
            val outcome = service.call("conversation_search", args("query" to "kitchen", "limit" to limit))
            assertFalse(outcome.ok)
            assertTrue(outcome.message.contains("limit"), outcome.message)
        }
    }

    @Test
    fun `the asking conversation is left out of its own results`() = withDatabase { database ->
        database.putSnapshot(
            "asking",
            snapshot("Parcel collection hours", 3_000, user("what did we say about the parcel collection hours")),
        )
        database.putSnapshot(
            "older",
            snapshot("Parcel collection hours", 1_000, user("the parcel collection hours are nine to five")),
        )
        val service = ConversationService(database, currentConversation = { "asking" })

        val outcome = service.call("conversation_search", args("query" to "parcel collection hours"))

        assertTrue(outcome.ok, outcome.message)
        assertEquals(
            listOf("older"),
            outcome.data!!.jsonArray.map { it.jsonObject["conversationId"]!!.jsonPrimitive.content },
        )
    }

    @Test
    fun `hits are announced for chips and still returned to the model`() = withDatabase { database ->
        database.putSnapshot(
            "c1",
            snapshot("Kitchen", 1_700_000_000_000, user("we will take the second quote")),
        )
        val announced = mutableListOf<List<Database.ConversationHit>>()
        val service = ConversationService(database, onHits = { announced += it })

        val outcome = service.call("conversation_search", args("query" to "second quote"))

        assertTrue(outcome.ok, outcome.message)
        assertEquals(1, outcome.data!!.jsonArray.size)
        assertEquals("c1", announced.single().single().conversationId)
    }

    @Test
    fun `a search with no hits announces nothing`() = withDatabase { database ->
        var announced = 0
        val service = ConversationService(database, onHits = { announced++ })

        val outcome = service.call("conversation_search", args("query" to "nothing here"))

        assertTrue(outcome.ok, outcome.message)
        assertEquals(0, announced)
    }
}
