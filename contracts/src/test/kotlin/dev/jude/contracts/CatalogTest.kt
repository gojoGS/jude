package dev.jude.contracts

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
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
        "conversation" to ConversationTools.all,
        "weather" to WeatherTools.all,
        "files" to FileTools.all,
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
        assertEquals(
            setOf("set_dnd", "call_contact", "reply_notification", "update_event", "delete_event"),
            confirmed,
        )
    }

    @Test
    fun `catalog sizes match the phone action surface`() {
        assertEquals(46, PhoneTools.all.size)
        assertEquals(listOf("file_issue"), FeedbackTools.all.map { it.name })
        assertEquals(
            listOf("memory_remember", "memory_forget", "memory_list", "memory_suggest"),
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
        assertEquals(listOf("conversation_search"), ConversationTools.all.map { it.name })
        assertEquals(listOf("weather"), WeatherTools.all.map { it.name })
        assertEquals(listOf("file_save"), FileTools.all.map { it.name })
    }

    @Test
    fun `file save schema requires the download url and carries the shared limits`() {
        val tool = FileTools.all.single()
        val properties = tool.inputSchema["properties"] as JsonObject

        assertEquals(FileSaveLimits.URL_MAX, properties.limit("url", "maxLength"))
        assertEquals(FileSaveLimits.NAME_MAX, properties.limit("name", "maxLength"))
        assertEquals(FileSaveLimits.MIME_MAX, properties.limit("mime", "maxLength"))
        assertEquals(
            listOf("url"),
            (tool.inputSchema["required"] as JsonArray).map { (it as JsonPrimitive).content },
        )
        assertTrue(tool.description.contains("file store"))
        assertTrue(FileTools.instructions.contains("file_save"))
    }

    @Test
    fun `conversation search schema carries the documented limits`() {
        val schema = ConversationTools.all.single().inputSchema
        val properties = schema["properties"] as JsonObject

        assertTrue(properties.containsKey("query"))
        assertTrue(properties.containsKey("limit"))
        assertTrue(properties.containsKey("sinceIso"))
        assertEquals(listOf("query"), (schema["required"] as JsonArray).map { (it as JsonPrimitive).content })
        assertEquals(ConversationTools.MAX_LIMIT, properties.limit("limit", "maximum"))
        assertEquals(1, properties.limit("limit", "minimum"))
        assertEquals(ConversationTools.MAX_QUERY_LENGTH, properties.limit("query", "maxLength"))
    }

    @Test
    fun `weather schema keeps coordinates, city, and the three-day default`() {
        val schema = WeatherTools.all.single().inputSchema
        val properties = schema["properties"] as JsonObject

        assertEquals("number", (properties["latitude"] as JsonObject)["type"]!!.jsonPrimitive.content)
        assertEquals("number", (properties["longitude"] as JsonObject)["type"]!!.jsonPrimitive.content)
        assertEquals("string", (properties["city"] as JsonObject)["type"]!!.jsonPrimitive.content)
        assertEquals(3, WeatherTools.DEFAULT_DAYS)
        assertEquals(WeatherTools.MIN_DAYS, properties.limit("days", "minimum"))
        assertEquals(WeatherTools.MAX_DAYS, properties.limit("days", "maximum"))
        val daysDescription = ((properties["days"] as JsonObject)["description"] as JsonPrimitive).content
        assertTrue(daysDescription.contains("default 3"), daysDescription)
        assertTrue(WeatherTools.all.single().description.contains("3-day"), WeatherTools.all.single().description)
        // Coordinates or city are alternatives, so no field is unconditionally required.
        assertEquals(null, schema["required"])
        assertTrue(WeatherTools.instructions.contains("latitude"))
        assertTrue(WeatherTools.instructions.contains("city"))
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
    fun `reply notification schema keeps the quick reply limits`() {
        val tool = PhoneTools.all.single { it.name == "reply_notification" }
        val properties = tool.inputSchema["properties"] as JsonObject
        assertEquals(1, properties.limit("key", "minLength"))
        assertEquals(ReplyLimits.MAX_KEY, properties.limit("key", "maxLength"))
        assertEquals(1, properties.limit("text", "minLength"))
        assertEquals(ReplyLimits.MAX_TEXT, properties.limit("text", "maxLength"))
        assertEquals(
            listOf("key", "text"),
            (tool.inputSchema["required"] as JsonArray).map { (it as JsonPrimitive).content },
        )
        assertTrue(tool.confirm)
        assertTrue(tool.description.contains("${ReplyLimits.MAX_TEXT} characters"))
        assertTrue(tool.description.contains("one reply per call"))
        assertTrue(tool.description.contains("quiet hours", ignoreCase = true))
        assertTrue(tool.description.contains("asked in the last turn"))
    }

    @Test
    fun `phone and backend title caps stay distinct on purpose`() {
        assertTrue(SnapshotLimits.PHONE_TITLE_CHARS < SnapshotLimits.BACKEND_TITLE_CHARS)
    }

    @Test
    fun `reminder and task tools are pinned in the phone catalog`() {
        val tools = PhoneTools.all.associateBy { it.name }
        val names = setOf("reminder_add", "reminder_list", "reminder_update", "reminder_done")
        assertTrue(tools.keys.containsAll(names))
        assertTrue((tools.getValue("reminder_add").inputSchema["properties"] as JsonObject)
            .containsKey("dueAt"))
        assertTrue((tools.getValue("reminder_add").inputSchema["properties"] as JsonObject)
            .containsKey("inMinutes"))
        assertTrue((tools.getValue("reminder_list").inputSchema["properties"] as JsonObject)
            .containsKey("filter"))
        assertEquals(
            listOf("id", "done"),
            (tools.getValue("reminder_done").inputSchema["required"] as JsonArray)
                .map { (it as JsonPrimitive).content },
        )
    }

    @Test
    fun `automation tools are pinned in the phone catalog`() {
        val tools = PhoneTools.all.associateBy { it.name }
        val names = setOf(
            "automation_create",
            "automation_list",
            "automation_update",
            "automation_pause",
            "automation_delete",
        )
        assertTrue(tools.keys.containsAll(names))
        val createProperties = tools.getValue("automation_create").inputSchema["properties"] as JsonObject
        assertTrue(createProperties.containsKey("trigger"))
        assertTrue(createProperties.containsKey("action"))
        assertTrue(createProperties.containsKey("phone_args"))
        val triggers = ((createProperties["trigger"] as JsonObject)["enum"] as JsonArray)
            .map { (it as JsonPrimitive).content }
        assertTrue(triggers.contains("calendar"))
        assertTrue(triggers.contains("geofence"))
        assertTrue(triggers.contains("webhook"))
        val lead = createProperties["leadMinutes"] as JsonObject
        assertEquals(AutomationLimits.CALENDAR_LEAD_MIN, (lead["minimum"] as JsonPrimitive).int)
        assertEquals(AutomationLimits.CALENDAR_LEAD_MAX, (lead["maximum"] as JsonPrimitive).int)

        val latitude = createProperties["latitude"] as JsonObject
        val longitude = createProperties["longitude"] as JsonObject
        val radius = createProperties["radiusMeters"] as JsonObject
        assertEquals("number", (latitude["type"] as JsonPrimitive).content)
        assertEquals(AutomationLimits.GEOFENCE_LATITUDE_MIN, (latitude["minimum"] as JsonPrimitive).double)
        assertEquals(AutomationLimits.GEOFENCE_LATITUDE_MAX, (latitude["maximum"] as JsonPrimitive).double)
        assertEquals(AutomationLimits.GEOFENCE_LONGITUDE_MIN, (longitude["minimum"] as JsonPrimitive).double)
        assertEquals(AutomationLimits.GEOFENCE_LONGITUDE_MAX, (longitude["maximum"] as JsonPrimitive).double)
        assertEquals(AutomationLimits.GEOFENCE_RADIUS_MIN, (radius["minimum"] as JsonPrimitive).int)
        assertEquals(AutomationLimits.GEOFENCE_RADIUS_MAX, (radius["maximum"] as JsonPrimitive).int)
        assertEquals(AutomationLimits.GEOFENCE_LABEL_MAX, createProperties.limit("label", "maxLength"))
        assertEquals(
            listOf("title", "trigger", "action"),
            (tools.getValue("automation_create").inputSchema["required"] as JsonArray)
                .map { (it as JsonPrimitive).content },
        )
        assertEquals(
            listOf("id", "paused"),
            (tools.getValue("automation_pause").inputSchema["required"] as JsonArray)
                .map { (it as JsonPrimitive).content },
        )
        assertEquals(AutomationLimits.DAILY_CAP, 10)
    }

    @Test
    fun `calendar write tools are pinned in the phone catalog`() {
        val tools = PhoneTools.all.associateBy { it.name }
        assertTrue(
            tools.keys.containsAll(
                setOf("create_event", "update_event", "delete_event", "undo_event_delete"),
            ),
        )
        val create = tools.getValue("create_event")
        val createProperties = create.inputSchema["properties"] as JsonObject
        assertTrue(createProperties.containsKey("title"))
        assertTrue(createProperties.containsKey("start"))
        assertTrue(createProperties.containsKey("end"))
        assertTrue(createProperties.containsKey("durationMinutes"))
        assertTrue(createProperties.containsKey("all_day"))
        assertTrue(createProperties.containsKey("calendarId"))
        assertTrue(createProperties.containsKey("calendarName"))
        assertTrue(createProperties.containsKey("attendees"))
        assertEquals(
            listOf("title", "start"),
            (create.inputSchema["required"] as JsonArray).map { (it as JsonPrimitive).content },
        )
        assertEquals(CalendarWriteLimits.TITLE_MAX, createProperties.limit("title", "maxLength"))
        assertEquals(
            CalendarWriteLimits.DURATION_MAX_MINUTES,
            createProperties.limit("durationMinutes", "maximum"),
        )
        assertTrue(create.description.contains("queued for the calendar app"))
        assertFalse(create.confirm)

        // A destructive edit or delete always asks on the phone first.
        assertTrue(tools.getValue("update_event").confirm)
        assertTrue(tools.getValue("delete_event").confirm)
        assertTrue(tools.getValue("delete_event").description.contains("reversible for 24 hours"))
        assertFalse(tools.getValue("undo_event_delete").confirm)

        val update = tools.getValue("update_event").inputSchema
        assertEquals(
            listOf("id"),
            (update["required"] as JsonArray).map { (it as JsonPrimitive).content },
        )
        val delete = tools.getValue("delete_event").inputSchema
        val deleteProperties = delete["properties"] as JsonObject
        assertTrue(deleteProperties.containsKey("instanceStart"))
        val scopes = (deleteProperties["scope"] as JsonObject)["enum"] as JsonArray
        assertEquals(
            listOf("all", "single"),
            scopes.map { (it as JsonPrimitive).content },
        )
    }

    private fun JsonObject.limit(property: String, key: String): Int =
        ((this[property] as JsonObject)[key] as JsonPrimitive).int
}
