package dev.jude.contracts

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Guards the hand-ported catalogs: a typo in a schema key would otherwise only surface as a model
 * calling a tool the phone rejects.
 */
class CatalogTest {
    private val catalogs = listOf("phone" to PhoneTools.all, "feedback" to FeedbackTools.all)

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
        assertEquals(28, PhoneTools.all.size)
        assertEquals(listOf("file_issue"), FeedbackTools.all.map { it.name })
    }

    @Test
    fun `confirmation schema limits match the shared constants`() {
        val schema = PhoneTools.all.single { it.name == "request_confirmation" }.inputSchema
        val properties = schema["properties"] as JsonObject
        assertEquals(ConfirmLimits.TITLE_MIN, properties.limit("title", "minLength"))
        assertEquals(ConfirmLimits.TITLE_MAX, properties.limit("title", "maxLength"))
        assertEquals(ConfirmLimits.MESSAGE_MAX, properties.limit("message", "maxLength"))
        assertEquals(ConfirmLimits.KIND_MAX, properties.limit("kind", "maxLength"))
        assertEquals(ConfirmLimits.NOTE_MAX, properties.limit("note", "maxLength"))
        assertEquals(ConfirmLimits.ALLOW_LABEL_MAX, properties.limit("allowLabel", "maxLength"))

        val fields = properties["fields"] as JsonObject
        assertEquals(ConfirmLimits.FIELDS_MAX, (fields["maxItems"] as JsonPrimitive).int)
        val fieldProperties = (fields["items"] as JsonObject)["properties"] as JsonObject
        assertEquals(ConfirmLimits.FIELD_LABEL_MIN, fieldProperties.limit("label", "minLength"))
        assertEquals(ConfirmLimits.FIELD_LABEL_MAX, fieldProperties.limit("label", "maxLength"))
        assertEquals(ConfirmLimits.FIELD_VALUE_MIN, fieldProperties.limit("value", "minLength"))
        assertEquals(ConfirmLimits.FIELD_VALUE_MAX, fieldProperties.limit("value", "maxLength"))
    }

    @Test
    fun `phone and backend title caps stay distinct on purpose`() {
        assertTrue(SnapshotLimits.PHONE_TITLE_CHARS < SnapshotLimits.BACKEND_TITLE_CHARS)
    }

    private fun JsonObject.limit(property: String, key: String): Int =
        ((this[property] as JsonObject)[key] as JsonPrimitive).int
}
