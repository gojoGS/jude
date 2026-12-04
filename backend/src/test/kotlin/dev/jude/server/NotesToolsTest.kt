package dev.jude.server

import dev.jude.contracts.ConversationTools
import dev.jude.contracts.FileTools
import dev.jude.contracts.MemoryTools
import dev.jude.contracts.NotesTools
import dev.jude.contracts.PhoneTools
import dev.jude.contracts.ToolOutcome
import dev.jude.contracts.WeatherTools
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NotesToolsTest {
    private fun withService(block: suspend (NotesService) -> Unit) = runTest {
        val dir = Files.createTempDirectory("jude-notes-tools-test")
        val database = Database.open(dir.resolve("state.db"))
        try {
            block(NotesService(database))
        } finally {
            database.close()
        }
    }

    private fun args(vararg values: Pair<String, Any>) = buildJsonObject {
        for ((key, value) in values) {
            when (value) {
                is Int -> put(key, value)
                is Boolean -> put(key, value)
                else -> put(key, value.toString())
            }
        }
    }

    private suspend fun NotesService.add(list: String, item: String) =
        call("list_add", args("list" to list, "item" to item))

    @Test
    fun `notes tool names route to the notes store and nothing else does`() = runTest {
        val phoneCalls = mutableListOf<String>()
        val memoryCalls = mutableListOf<String>()
        val notesCalls = mutableListOf<String>()
        val router = AssistantToolRouter(
            phone = { name, _ ->
                phoneCalls += name
                ToolOutcome(true, "phone")
            },
            memory = { name, _ ->
                memoryCalls += name
                ToolOutcome(true, "memory")
            },
            notes = { name, _ ->
                notesCalls += name
                ToolOutcome(true, "notes")
            },
        )

        for (tool in NotesTools.all) {
            assertEquals("notes", router.call(tool.name, JsonObject(emptyMap())).message)
        }
        assertEquals(NotesTools.all.map { it.name }, notesCalls)

        for (tool in MemoryTools.all) {
            assertEquals("memory", router.call(tool.name, JsonObject(emptyMap())).message)
        }
        assertEquals(MemoryTools.all.map { it.name }, memoryCalls)

        // Near misses and the phone catalogs stay on the phone relay.
        for (name in listOf("set_timer", "list_reminders", "list_items", "note", "notes_save", "phone_note_save")) {
            assertEquals("phone", router.call(name, JsonObject(emptyMap())).message)
        }
        assertEquals(
            listOf("set_timer", "list_reminders", "list_items", "note", "notes_save", "phone_note_save"),
            phoneCalls,
        )
    }

    @Test
    fun `the phone server exposes the notes catalog too`() {
        val server = phoneToolServer { _, _ -> ToolOutcome(true, "unused") }.server
        val names = server.tools.keys.toList()

        assertEquals(
            PhoneTools.all.size + MemoryTools.all.size + NotesTools.all.size +
                ConversationTools.all.size + WeatherTools.all.size + FileTools.all.size,
            names.size,
        )
        assertEquals(names.size, names.toSet().size)
        assertTrue(names.containsAll(NotesTools.all.map { it.name }))
        assertTrue(names.containsAll(FileTools.all.map { it.name }))
        assertTrue(phoneServerInstructions.contains(NotesTools.instructions))
    }

    @Test
    fun `note save, search, and delete round-trip`() = withService { service ->
        val saved = service.call(
            "note_save",
            args("title" to "wifi", "body" to "the code is on the router"),
        )
        assertTrue(saved.ok, saved.message)
        assertEquals("Saved note \"wifi\".", saved.message)
        assertEquals("wifi", saved.data!!.jsonObject["title"]!!.jsonPrimitive.content)

        assertTrue(service.call("note_save", args("title" to "wifi", "body" to "new code")).ok)
        val searched = service.call("note_search", args("query" to "NEW"))
        assertTrue(searched.ok, searched.message)
        val notes = searched.data!!.jsonArray
        assertEquals(1, notes.size)
        assertEquals("new code", notes.single().jsonObject["body"]!!.jsonPrimitive.content)

        assertTrue(service.call("note_delete", args("title" to "wifi")).ok)
        val missing = service.call("note_delete", args("title" to "wifi"))
        assertFalse(missing.ok)
        assertTrue(missing.message.contains("No note titled \"wifi\""), missing.message)

        val empty = service.call("note_search", JsonObject(emptyMap()))
        assertTrue(empty.ok, empty.message)
        assertEquals("No notes saved.", empty.message)
        assertEquals(0, empty.data!!.jsonArray.size)
    }

    @Test
    fun `note search honours the limit and reports a miss by query`() = withService { service ->
        repeat(5) { index -> service.call("note_save", args("title" to "note-$index", "body" to "body-$index")) }

        val limited = service.call("note_search", args("limit" to 2))
        assertTrue(limited.ok, limited.message)
        assertEquals(2, limited.data!!.jsonArray.size)

        val miss = service.call("note_search", args("query" to "nothing-here"))
        assertTrue(miss.ok, miss.message)
        assertTrue(miss.message.contains("No notes match \"nothing-here\""), miss.message)
    }

    @Test
    fun `note caps come back as tool errors, not crashes`() = withService { service ->
        val longTitle = service.call(
            "note_save",
            args("title" to "t".repeat(NotesTools.MAX_TITLE_LENGTH + 1), "body" to "body"),
        )
        assertFalse(longTitle.ok)
        assertTrue(longTitle.message.contains("${NotesTools.MAX_TITLE_LENGTH}"), longTitle.message)

        val longBody = service.call(
            "note_save",
            args("title" to "title", "body" to "b".repeat(NotesTools.MAX_BODY_LENGTH + 1)),
        )
        assertFalse(longBody.ok)
        assertTrue(longBody.message.contains("${NotesTools.MAX_BODY_LENGTH}"), longBody.message)

        assertFalse(service.call("note_save", args("title" to " ", "body" to "body")).ok)
    }

    @Test
    fun `list add appends once and says when the item already exists`() = withService { service ->
        val added = service.add("shopping list", "milk")
        assertTrue(added.ok, added.message)
        assertEquals("Added \"milk\" to \"shopping list\".", added.message)

        val again = service.add("Shopping List", "MILK")
        assertTrue(again.ok, again.message)
        assertEquals("\"milk\" is already on \"shopping list\".", again.message)
        assertEquals("false", again.data!!.jsonObject["added"]!!.jsonPrimitive.content)

        val shown = service.call("list_show", args("list" to "shopping list"))
        assertEquals(1, shown.data!!.jsonObject["total"]!!.jsonPrimitive.content.toInt())
    }

    @Test
    fun `list add enforces the item cap`() = withService { service ->
        val longItem = service.add("shopping list", "i".repeat(NotesTools.MAX_ITEM_LENGTH + 1))
        assertFalse(longItem.ok)
        assertTrue(longItem.message.contains("${NotesTools.MAX_ITEM_LENGTH}"), longItem.message)

        repeat(NotesTools.MAX_ITEMS_PER_LIST) { index -> service.add("full", "item-$index") }
        val full = service.add("full", "one more")
        assertFalse(full.ok)
        assertTrue(full.message.contains("full"), full.message)
    }

    @Test
    fun `list show reports done state and counts`() = withService { service ->
        service.add("shopping list", "milk")
        service.add("shopping list", "bread")
        assertTrue(service.call("list_done", args("list" to "shopping list", "item" to "milk")).ok)

        val shown = service.call("list_show", args("list" to "shopping list"))
        assertTrue(shown.ok, shown.message)
        assertEquals("\"shopping list\" has 2 items, 1 left.", shown.message)
        val data = shown.data!!.jsonObject
        assertEquals("2", data["total"]!!.jsonPrimitive.content)
        assertEquals("1", data["remaining"]!!.jsonPrimitive.content)
        val items = data["items"]!!.jsonArray
        assertEquals(listOf("milk", "bread"), items.map { it.jsonObject["text"]!!.jsonPrimitive.content })
        assertEquals(
            listOf("true", "false"),
            items.map { it.jsonObject["done"]!!.jsonPrimitive.content },
        )

        val empty = service.call("list_show", args("list" to "nothing"))
        assertTrue(empty.ok, empty.message)
        assertEquals("The list \"nothing\" is empty.", empty.message)
    }

    @Test
    fun `list done crosses off an exact or unique partial item and rejects the rest`() = withService { service ->
        service.add("shopping list", "milk")
        service.add("shopping list", "oat milk")
        service.add("shopping list", "bread")

        val exact = service.call("list_done", args("list" to "shopping list", "item" to "BREAD"))
        assertTrue(exact.ok, exact.message)
        assertEquals("Crossed off \"bread\" on \"shopping list\".", exact.message)

        val already = service.call("list_done", args("list" to "shopping list", "item" to "bread"))
        assertTrue(already.ok, already.message)
        assertTrue(already.message.contains("already crossed off"), already.message)

        val ambiguous = service.call("list_done", args("list" to "shopping list", "item" to "mil"))
        assertFalse(ambiguous.ok)
        assertTrue(ambiguous.message.contains("milk, oat milk"), ambiguous.message)
        assertTrue(ambiguous.message.contains("Say which one"), ambiguous.message)

        val missing = service.call("list_done", args("list" to "shopping list", "item" to "eggs"))
        assertFalse(missing.ok)
        assertTrue(missing.message.contains("No item matching \"eggs\""), missing.message)

        val empty = service.call("list_done", args("list" to "empty list", "item" to "eggs"))
        assertFalse(empty.ok)
        assertEquals("The list \"empty list\" is empty.", empty.message)
    }

    @Test
    fun `list remove uses the same matching rules`() = withService { service ->
        service.add("shopping list", "milk")
        service.add("shopping list", "oat milk")

        val ambiguous = service.call("list_remove", args("list" to "shopping list", "item" to "mil"))
        assertFalse(ambiguous.ok)
        assertTrue(ambiguous.message.contains("milk, oat milk"), ambiguous.message)

        val removed = service.call("list_remove", args("list" to "shopping list", "item" to "oat"))
        assertTrue(removed.ok, removed.message)
        assertEquals("Removed \"oat milk\" from \"shopping list\".", removed.message)

        val missing = service.call("list_remove", args("list" to "shopping list", "item" to "eggs"))
        assertFalse(missing.ok)
        assertTrue(missing.message.contains("No item matching \"eggs\""), missing.message)
    }

    @Test
    fun `list clear reports what it removed and handles only_done`() = withService { service ->
        assertEquals("The list \"shopping list\" was already empty.", service.call(
            "list_clear",
            args("list" to "shopping list"),
        ).message)

        service.add("shopping list", "milk")
        service.add("shopping list", "bread")
        service.call("list_done", args("list" to "shopping list", "item" to "milk"))

        val doneOnly = service.call("list_clear", args("list" to "shopping list", "only_done" to true))
        assertTrue(doneOnly.ok, doneOnly.message)
        assertEquals("Removed 1 item from \"shopping list\".", doneOnly.message)

        val cleared = service.call("list_clear", args("list" to "shopping list"))
        assertTrue(cleared.ok, cleared.message)
        assertEquals("Removed 1 item from \"shopping list\".", cleared.message)
        assertTrue(service.call("list_clear", args("list" to "shopping list")).message.contains("already empty"))
    }

    @Test
    fun `list lists returns names with remaining counts`() = withService { service ->
        val empty = service.call("list_lists", JsonObject(emptyMap()))
        assertTrue(empty.ok, empty.message)
        assertEquals("No lists yet.", empty.message)
        assertEquals(0, empty.data!!.jsonArray.size)

        service.add("shopping list", "milk")
        service.add("shopping list", "bread")
        service.call("list_done", args("list" to "shopping list", "item" to "milk"))
        service.add("work", "timesheet")

        val lists = service.call("list_lists", JsonObject(emptyMap()))
        assertEquals("shopping list (1 left), work (1 left).", lists.message)
        assertEquals(
            listOf("shopping list", "work"),
            lists.data!!.jsonArray.map { it.jsonObject["list"]!!.jsonPrimitive.content },
        )
    }

    @Test
    fun `unknown names and blank arguments are tool errors`() = withService { service ->
        val unknown = service.call("note_show", JsonObject(emptyMap()))
        assertFalse(unknown.ok)
        assertTrue(unknown.message.contains("unknown notes tool"), unknown.message)

        assertFalse(service.call("list_show", args("list" to "  ")).ok)
        assertFalse(service.add("  ", "item").ok)
        assertFalse(service.add("list", "  ").ok)
    }
}
