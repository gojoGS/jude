package dev.jude.server

import dev.jude.contracts.NotesTools
import kotlinx.coroutines.test.runTest
import java.nio.file.Files
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NotesTest {
    private fun withDatabase(block: suspend (Database) -> Unit) = runTest {
        val dir = Files.createTempDirectory("jude-notes-test")
        val database = Database.open(dir.resolve("state.db"))
        try {
            block(database)
        } finally {
            database.close()
        }
    }

    private fun item(id: Long, text: String, done: Boolean = false) = ListItem(
        id = id,
        listName = "shopping list",
        text = text,
        done = done,
        createdAt = "2026-11-25T10:00:00Z",
        updatedAt = "2026-11-25T10:00:00Z",
    )

    @Test
    fun `tables are created on an existing database file`() = runTest {
        val dir = Files.createTempDirectory("jude-notes-migrate")
        val file = dir.resolve("state.db")
        val first = Database.open(file)
        first.saveNote("title", "body")
        first.addListItem("shopping list", "milk")
        first.close()

        // Reopening is the migration path: CREATE TABLE IF NOT EXISTS must leave the rows alone.
        val second = Database.open(file)
        try {
            assertEquals("body", second.notes(null, 10).single().body)
            assertEquals("milk", second.listItems("shopping list").single().text)
        } finally {
            second.close()
        }
    }

    @Test
    fun `save note upserts by title and keeps the creation time`() = withDatabase { database ->
        val first = database.saveNote("wifi", "old code")
        val second = database.saveNote("wifi", "new code")

        assertEquals("new code", second.body)
        assertEquals(first.createdAt, second.createdAt)
        assertTrue(!Instant.parse(second.updatedAt).isBefore(Instant.parse(first.updatedAt)))
        assertEquals(1, database.notes(null, 10).size)
        assertEquals("new code", database.notes(null, 10).single().body)
    }

    @Test
    fun `note search matches title and body ignoring case, newest first`() = withDatabase { database ->
        database.saveNote("Shopping", "buy OAT milk")
        database.saveNote("Work", "send the report")
        database.saveNote("Recipes", "oat pancakes")

        assertEquals(setOf("Shopping", "Recipes"), database.notes("OAT", 10).map { it.title }.toSet())
        assertEquals(listOf("Recipes", "Shopping"), database.notes("oat", 10).map { it.title })
        assertEquals(2, database.notes(null, 2).size)
    }

    @Test
    fun `note caps are enforced on title, body, and count`() = withDatabase { database ->
        assertEquals(
            "t".repeat(NotesTools.MAX_TITLE_LENGTH),
            database.saveNote("t".repeat(NotesTools.MAX_TITLE_LENGTH), "body").title,
        )
        assertFailsWith<IllegalArgumentException> {
            database.saveNote("t".repeat(NotesTools.MAX_TITLE_LENGTH + 1), "body")
        }
        assertFailsWith<IllegalArgumentException> {
            database.saveNote("other", "b".repeat(NotesTools.MAX_BODY_LENGTH + 1))
        }
        assertFailsWith<IllegalArgumentException> { database.saveNote("  ", "body") }
        assertFailsWith<IllegalArgumentException> { database.saveNote("title", "  ") }
    }

    @Test
    fun `the store stops at five hundred notes but still updates existing ones`() = withDatabase { database ->
        repeat(NotesTools.MAX_NOTES) { index ->
            database.saveNote("note-$index", "body-$index")
        }

        val full = assertFailsWith<IllegalArgumentException> {
            database.saveNote("overflow", "nope")
        }
        assertTrue(full.message!!.contains("full"), full.message)

        assertEquals("changed", database.saveNote("note-0", "changed").body)
        assertEquals(NotesTools.MAX_NOTES, database.notes(null, NotesTools.MAX_NOTES + 1).size)
    }

    @Test
    fun `delete note removes only the exact title`() = withDatabase { database ->
        database.saveNote("keep", "one")
        database.saveNote("drop", "two")

        assertTrue(database.deleteNote("drop"))
        assertEquals(listOf("keep"), database.notes(null, 10).map { it.title })
        assertFalse(database.deleteNote("drop"))
        assertFalse(database.deleteNote("DROP"))
        assertFailsWith<IllegalArgumentException> { database.deleteNote(" ") }
    }

    @Test
    fun `list add dedupes case-insensitively and keeps the first spelling`() = withDatabase { database ->
        val first = database.addListItem("shopping list", "Milk")
        assertTrue(first.added)

        val duplicate = database.addListItem("Shopping List", "milk")
        assertFalse(duplicate.added)
        assertEquals("Milk", duplicate.item.text)
        assertEquals("shopping list", duplicate.item.listName)
        assertEquals(1, database.listItems("shopping list").size)

        database.addListItem("shopping list", "Kávé")
        assertFalse(database.addListItem("shopping list", "KÁVÉ").added)
        assertEquals(2, database.listItems("shopping list").size)
    }

    @Test
    fun `list names compare ignoring case and keep the stored spelling`() = withDatabase { database ->
        database.addListItem("Shopping List", "milk")

        val added = database.addListItem("shopping list", "bread")
        assertTrue(added.added)
        assertEquals("Shopping List", added.item.listName)
        assertEquals(listOf("milk", "bread"), database.listItems("SHOPPING LIST").map { it.text })
        assertEquals(listOf(ListSummary("Shopping List", remaining = 2, total = 2)), database.listSummaries())
    }

    @Test
    fun `list caps are enforced on name, item, and count`() = withDatabase { database ->
        database.addListItem("n".repeat(NotesTools.MAX_LIST_NAME_LENGTH), "i".repeat(NotesTools.MAX_ITEM_LENGTH))
        assertFailsWith<IllegalArgumentException> {
            database.addListItem("n".repeat(NotesTools.MAX_LIST_NAME_LENGTH + 1), "item")
        }
        assertFailsWith<IllegalArgumentException> {
            database.addListItem("list", "i".repeat(NotesTools.MAX_ITEM_LENGTH + 1))
        }
        assertFailsWith<IllegalArgumentException> { database.addListItem("  ", "item") }
        assertFailsWith<IllegalArgumentException> { database.addListItem("list", "  ") }

        val list = "full"
        repeat(NotesTools.MAX_ITEMS_PER_LIST) { index -> database.addListItem(list, "item-$index") }
        val full = assertFailsWith<IllegalArgumentException> { database.addListItem(list, "one more") }
        assertTrue(full.message!!.contains("full"), full.message)
        assertEquals(NotesTools.MAX_ITEMS_PER_LIST, database.listItems(list).size)
        assertEquals(NotesTools.MAX_ITEMS_PER_LIST, database.clearListItems(list, onlyDone = false))
    }

    @Test
    fun `done, summaries, and clear track only the undone rows they should`() = withDatabase { database ->
        val milk = database.addListItem("shopping list", "milk").item
        database.addListItem("shopping list", "bread")
        database.addListItem("work", "timesheet")

        assertTrue(database.setListItemDone(milk.id, done = true))
        assertTrue(database.listItems("shopping list").first { it.id == milk.id }.done)
        assertEquals(
            listOf(ListSummary("shopping list", remaining = 1, total = 2), ListSummary("work", remaining = 1, total = 1)),
            database.listSummaries(),
        )

        assertEquals(1, database.clearListItems("shopping list", onlyDone = true))
        assertEquals(listOf("bread"), database.listItems("shopping list").map { it.text })
        assertEquals(1, database.clearListItems("shopping list", onlyDone = false))
        assertEquals(emptyList(), database.listItems("shopping list"))
        assertEquals(0, database.clearListItems("shopping list", onlyDone = false))
        assertEquals(listOf("timesheet"), database.listItems("work").map { it.text })
    }

    @Test
    fun `item matching prefers exact, falls back to a unique part, and reports ambiguity`() {
        val items = listOf(item(1, "milk"), item(2, "oat milk"), item(3, "bread"))

        assertEquals(1L, (matchListItem(items, "milk") as ItemMatch.One).item.id)
        assertEquals(3L, (matchListItem(items, "BREAD") as ItemMatch.One).item.id)
        val partial = matchListItem(items, "oat") as ItemMatch.One
        assertEquals(2L, partial.item.id)

        val ambiguous = matchListItem(items, "mil") as ItemMatch.Ambiguous
        assertEquals(listOf("milk", "oat milk"), ambiguous.candidates.map { it.text })

        assertEquals(ItemMatch.Missing, matchListItem(items, "eggs"))
        assertEquals(ItemMatch.Missing, matchListItem(items, "  "))
    }
}
