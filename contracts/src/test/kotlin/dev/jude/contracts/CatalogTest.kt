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
}
