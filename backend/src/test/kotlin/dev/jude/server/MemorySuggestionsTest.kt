package dev.jude.server

import dev.jude.contracts.MemoryTools
import dev.jude.contracts.ToolOutcome
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MemorySuggestionsTest {
    private fun withDatabase(block: suspend (Database) -> Unit) = runTest {
        val dir = Files.createTempDirectory("jude-memory-suggestions-test")
        val database = Database.open(dir.resolve("state.db"))
        try {
            block(database)
        } finally {
            database.close()
        }
    }

    private fun args(vararg values: Pair<String, String>) = buildJsonObject {
        for ((key, value) in values) put(key, value)
    }

    private suspend fun queued(database: Database, key: String, value: String): MemorySuggestion =
        assertIs<MemorySuggestResult.Queued>(database.suggestMemory(key, value)).suggestion

    @Test
    fun `a suggestion is never a memory and never reaches the prompt`() = withDatabase { database ->
        val suggestion = queued(database, "sister's birthday", "May 3")

        assertEquals("sister's birthday", suggestion.key)
        assertEquals("May 3", suggestion.value)
        assertNull(suggestion.conversationId)
        assertEquals(listOf("sister's birthday"), database.memorySuggestions().map { it.key })
        assertTrue(database.memories().isEmpty())
        assertNull(database.memory("sister's birthday"))
        assertNull(memoryPromptBlock(database.memories()))
    }

    @Test
    fun `suggesting the same key replaces the earlier value`() = withDatabase { database ->
        val first = queued(database, "home city", "Vienna")
        val second = queued(database, "home city", "Graz")

        assertEquals(first.id, second.id)
        assertEquals(1, database.memorySuggestions().size)
        assertEquals("Graz", database.memorySuggestions().single().value)
    }

    @Test
    fun `a key that is already remembered is not suggested`() = withDatabase { database ->
        database.rememberMemory("timezone", "UTC")

        assertEquals(
            MemorySuggestResult.AlreadyRemembered,
            database.suggestMemory("timezone", "Europe/Budapest"),
        )
        assertTrue(database.memorySuggestions().isEmpty())
        assertEquals("UTC", database.memory("timezone")?.value)
    }

    @Test
    fun `accept moves the suggestion into memories`() = withDatabase { database ->
        val suggestion = queued(database, "coffee order", "flat white")

        val entry = assertNotNull(database.acceptMemorySuggestion(suggestion.id))
        assertEquals("coffee order", entry.key)
        assertEquals("flat white", entry.value)
        assertEquals("flat white", database.memory("coffee order")?.value)
        assertTrue(database.memorySuggestions().isEmpty())
        assertNull(database.acceptMemorySuggestion(suggestion.id))
    }

    @Test
    fun `accept with an edit stores the edited value`() = withDatabase { database ->
        val suggestion = queued(database, "coffee order", "flat white")

        val entry = assertNotNull(database.acceptMemorySuggestion(suggestion.id, "  cortado  "))

        assertEquals("cortado", entry.value)
        assertEquals("cortado", database.memory("coffee order")?.value)
        assertTrue(database.memorySuggestions().isEmpty())
    }

    @Test
    fun `accept with an invalid edit stores nothing`() = withDatabase { database ->
        val suggestion = queued(database, "coffee order", "flat white")

        assertFailsWith<IllegalArgumentException> {
            database.acceptMemorySuggestion(suggestion.id, "v".repeat(MemoryTools.MAX_VALUE_LENGTH + 1))
        }
        assertTrue(database.memories().isEmpty())
        assertEquals(1, database.memorySuggestions().size)
    }

    @Test
    fun `accept deletes the suggestion row`() = withDatabase { database ->
        val suggestion = queued(database, "coffee order", "flat white")

        assertNotNull(database.acceptMemorySuggestion(suggestion.id))

        // A deleted row cannot be dismissed or accepted a second time.
        assertFalse(database.dismissMemorySuggestion(suggestion.id))
        assertNull(database.acceptMemorySuggestion(suggestion.id))
    }

    @Test
    fun `dismiss hides only the named suggestion and keeps its tombstone`() = withDatabase { database ->
        val keep = queued(database, "keep", "one")
        val drop = queued(database, "drop", "two")

        assertTrue(database.dismissMemorySuggestion(drop.id))
        assertEquals(listOf(keep.id), database.memorySuggestions().map { it.id })
        assertFalse(database.dismissMemorySuggestion(Long.MAX_VALUE))
        assertTrue(database.memories().isEmpty())
    }

    @Test
    fun `a dismissed key is never suggested again`() = withDatabase { database ->
        val suggestion = queued(database, "landlord", "call on Thursday")
        assertTrue(database.dismissMemorySuggestion(suggestion.id))

        assertEquals(MemorySuggestResult.Dismissed, database.suggestMemory("landlord", "call Friday"))
        assertTrue(database.memorySuggestions().isEmpty())
        assertTrue(database.memories().isEmpty())
        assertNull(memoryPromptBlock(database.memories()))
    }

    @Test
    fun `suggestions use the same limits as memories`() = withDatabase { database ->
        assertFailsWith<IllegalArgumentException> {
            database.suggestMemory("  ", "value")
        }
        assertFailsWith<IllegalArgumentException> {
            database.suggestMemory("key", "\n\t")
        }
        assertFailsWith<IllegalArgumentException> {
            database.suggestMemory("k".repeat(MemoryTools.MAX_KEY_LENGTH + 1), "value")
        }
        assertFailsWith<IllegalArgumentException> {
            database.suggestMemory("key", "v".repeat(MemoryTools.MAX_VALUE_LENGTH + 1))
        }
        assertEquals("padded", queued(database, " padded ", " value ").key)
    }

    @Test
    fun `the suggest tool records a suggestion and refuses an accepted key`() = withDatabase { database ->
        val service = MemoryService(database)

        val suggested = service.call(
            "memory_suggest",
            args("key" to "sister's birthday", "value" to "May 3"),
        )
        assertTrue(suggested.ok, suggested.message)
        assertEquals(1, service.suggestions().size)
        assertTrue(service.all().isEmpty())
        assertNull(memoryPromptBlock(service.all()))

        assertTrue(
            service.call("memory_remember", args("key" to "sister's birthday", "value" to "May 3")).ok,
        )
        val again = service.call(
            "memory_suggest",
            args("key" to "sister's birthday", "value" to "May 4"),
        )
        assertFalse(again.ok)
        assertTrue(again.message.contains("already a stored memory"), again.message)
        assertEquals("May 3", database.memory("sister's birthday")?.value)
    }

    @Test
    fun `the suggest tool refuses a dismissed key without queueing it`() = withDatabase { database ->
        val service = MemoryService(database)

        assertTrue(
            service.call("memory_suggest", args("key" to "landlord", "value" to "call Thursday")).ok,
        )
        val dismissed = service.suggestions().single()
        assertTrue(service.dismiss(dismissed.id))
        assertTrue(service.suggestions().isEmpty())

        val again = service.call("memory_suggest", args("key" to "landlord", "value" to "call Friday"))
        assertFalse(again.ok)
        assertTrue(again.message.contains("was dismissed"), again.message)
        assertTrue(service.suggestions().isEmpty())
        assertTrue(service.all().isEmpty())
        assertNull(memoryPromptBlock(service.all()))
    }

    @Test
    fun `invalid suggest arguments are tool errors, not crashes`() = withDatabase { database ->
        val service = MemoryService(database)

        val blank = service.call("memory_suggest", args("key" to " ", "value" to "x"))
        assertFalse(blank.ok)
        assertTrue(blank.message.contains("blank"), blank.message)

        val tooLong = service.call(
            "memory_suggest",
            args("key" to "k".repeat(MemoryTools.MAX_KEY_LENGTH + 1), "value" to "x"),
        )
        assertFalse(tooLong.ok)
        assertTrue(tooLong.message.contains("${MemoryTools.MAX_KEY_LENGTH}"), tooLong.message)
        assertTrue(service.suggestions().isEmpty())
    }

    @Test
    fun `the suggest tool outcome carries the queued id`() = withDatabase { database ->
        val service = MemoryService(database)

        val outcome = service.call(
            "memory_suggest",
            args("key" to "sister's birthday", "value" to "May 3"),
        )

        val data = assertIs<JsonObject>(outcome.data)
        val queued = service.suggestions().single()
        assertEquals(queued.id, (data["id"] as JsonPrimitive).content.toLong())
        assertEquals("sister's birthday", (data["key"] as JsonPrimitive).content)
        assertEquals("May 3", (data["value"] as JsonPrimitive).content)
    }

    @Test
    fun `the router announces a queued suggestion to the running turn`() = runTest {
        val announced = mutableListOf<Triple<Long, String, String>>()
        val router = AssistantToolRouter(
            phone = { _, _ -> error("phone tool must not be called") },
            memory = { _, _ ->
                ToolOutcome(
                    ok = true,
                    data = buildJsonObject {
                        put("id", 7L)
                        put("key", "sister's birthday")
                        put("value", "May 3")
                    },
                )
            },
            notes = { _, _ -> error("notes tool must not be called") },
            onMemorySuggestion = { id, key, value -> announced += Triple(id, key, value) },
        )

        router.call("memory_suggest", JsonObject(emptyMap()))

        assertEquals(listOf(Triple(7L, "sister's birthday", "May 3")), announced)
    }

    @Test
    fun `the router stays quiet when the suggestion was refused`() = runTest {
        val announced = mutableListOf<Long>()
        val router = AssistantToolRouter(
            phone = { _, _ -> error("phone tool must not be called") },
            memory = { _, _ ->
                ToolOutcome(false, "already a stored memory")
            },
            notes = { _, _ -> error("notes tool must not be called") },
            onMemorySuggestion = { id, _, _ -> announced += id },
        )

        router.call("memory_suggest", JsonObject(emptyMap()))

        assertTrue(announced.isEmpty())
    }

    @Test
    fun `the router sends memory_suggest to the memory store`() = runTest {
        val router = AssistantToolRouter(
            phone = { _, _ -> error("phone tool must not be called") },
            memory = { name, _ -> ToolOutcome(true, name) },
            notes = { _, _ -> error("notes tool must not be called") },
        )

        assertEquals("memory_suggest", router.call("memory_suggest", JsonObject(emptyMap())).message)
    }
}
