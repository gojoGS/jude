package dev.jude.contracts

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Guards the hand-ported catalogs: a typo in a schema key would otherwise only surface as a model
 * calling a tool the phone rejects.
 */
class CatalogTest {
    private val catalogs = listOf(
        "phone" to PhoneTools.all,
        "feedback" to FeedbackTools.all,
        "memory" to MemoryTools.all,
        "notes" to NotesTools.all,
    )

    @Test
    fun `names are unique within each catalog`() {
        for ((label, tools) in catalogs) {
            val names = tools.map { it.name }
            assertEquals(names.size, names.toSet().size, "$label catalog has duplicate tool names")
        }
    }

    @Test
    fun `every schema is an object with properties`() {
        for ((label, tools) in catalogs) {
            for (tool in tools) {
                val type = (tool.inputSchema["type"] as? JsonPrimitive)?.contentOrNull
                assertEquals("object", type, "$label/${tool.name} must be an object schema")
                assertTrue(tool.inputSchema["properties"] is JsonObject, "$label/${tool.name} needs properties")
            }
        }
    }

    @Test
    fun `required fields exist in properties`() {
        for ((label, tools) in catalogs) {
            for (tool in tools) {
                val properties = tool.inputSchema["properties"] as JsonObject
                val required = tool.inputSchema["required"] as? JsonArray ?: continue
                for (entry in required) {
                    val name = (entry as JsonPrimitive).content
                    assertTrue(
                        properties.containsKey(name),
                        "$label/${tool.name} requires '$name' but does not declare it",
                    )
                }
            }
        }
    }

    @Test
    fun `confirmation tools keep their flag`() {
        val confirmed = PhoneTools.all.filter { it.confirm }.map { it.name }.toSet()
        assertEquals(setOf("set_dnd", "call_contact"), confirmed)
    }

    @Test
    fun `catalog sizes match the phone action surface`() {
        assertEquals(30, PhoneTools.all.size)
        assertEquals(listOf("file_issue"), FeedbackTools.all.map { it.name })
        assertEquals(
            listOf("memory_remember", "memory_forget", "memory_list"),
            MemoryTools.all.map { it.name },
        )
        assertEquals(
            listOf(
                "note_save",
                "note_search",
                "note_delete",
                "list_add",
                "list_show",
                "list_done",
                "list_remove",
                "list_clear",
                "list_lists",
            ),
            NotesTools.all.map { it.name },
        )
    }

    @Test
    fun `memory tools warn against storing secrets`() {
        for (tool in MemoryTools.all) {
            assertTrue(
                tool.description.contains("secrets", ignoreCase = true),
                "memory/${tool.name} must warn against secrets",
            )
            assertTrue(
                tool.description.contains("password", ignoreCase = true),
                "memory/${tool.name} must name passwords explicitly",
            )
        }
    }

    @Test
    fun `notes tools say they are notes and lists, not reminders`() {
        val names = NotesTools.all.map { it.name }.toSet()
        assertEquals(
            setOf(
                "note_save",
                "note_search",
                "note_delete",
                "list_add",
                "list_show",
                "list_done",
                "list_remove",
                "list_clear",
                "list_lists",
            ),
            names,
        )
        for (tool in NotesTools.all) {
            assertTrue(
                tool.description.contains("not reminders or alarms") ||
                    tool.description.contains("not timers, reminders, or alarms"),
                "notes/${tool.name} must say it is not a reminder",
            )
            assertTrue(tool.description.length <= 400, "notes/${tool.name} description is too long to speak")
        }
    }

    @Test
    fun `notes tool schemas carry the documented limits`() {
        val tools = NotesTools.all.associateBy { it.name }
        fun properties(name: String): JsonObject =
            (tools.getValue(name).inputSchema["properties"] as JsonObject)

        fun limit(name: String, property: String, keyword: String): String? =
            ((properties(name)[property] as? JsonObject)?.get(keyword) as? JsonPrimitive)?.contentOrNull

        assertEquals("${NotesTools.MAX_TITLE_LENGTH}", limit("note_save", "title", "maxLength"))
        assertEquals("${NotesTools.MAX_BODY_LENGTH}", limit("note_save", "body", "maxLength"))
        assertEquals("${NotesTools.MAX_LIST_NAME_LENGTH}", limit("list_add", "list", "maxLength"))
        assertEquals("${NotesTools.MAX_ITEM_LENGTH}", limit("list_add", "item", "maxLength"))
        assertTrue(properties("note_search").containsKey("query"))
        assertTrue(properties("note_search").containsKey("limit"))
        assertTrue(properties("list_clear").containsKey("only_done"))
        assertEquals(0, properties("list_lists").size)
    }
}
