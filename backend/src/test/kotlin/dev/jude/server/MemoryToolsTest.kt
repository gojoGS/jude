package dev.jude.server

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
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
import kotlinx.serialization.json.put
import org.slf4j.LoggerFactory
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MemoryToolsTest {
    private fun withDatabase(block: suspend (Database) -> Unit) = runTest {
        val dir = Files.createTempDirectory("jude-memory-tools-test")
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

    @Test
    fun `memory names route to the store and phone tools stay on the phone`() = runTest {
        val phoneCalls = mutableListOf<String>()
        val memoryCalls = mutableListOf<String>()
        val fileCalls = mutableListOf<String>()
        val router = AssistantToolRouter(
            phone = { name, _ ->
                phoneCalls += name
                ToolOutcome(true, "phone")
            },
            memory = { name, _ ->
                memoryCalls += name
                ToolOutcome(true, "memory")
            },
            notes = { _, _ -> ToolOutcome(false, "unexpected notes call") },
            files = { name, _ ->
                fileCalls += name
                ToolOutcome(true, "file")
            },
        )

        for (tool in MemoryTools.all) {
            assertEquals("memory", router.call(tool.name, JsonObject(emptyMap())).message)
        }
        assertEquals(MemoryTools.all.map { it.name }, memoryCalls)

        assertEquals("phone", router.call("set_timer", JsonObject(emptyMap())).message)
        assertEquals("phone", router.call("not_a_tool", JsonObject(emptyMap())).message)
        assertEquals(listOf("set_timer", "not_a_tool"), phoneCalls)

        assertEquals("file", router.call(FileTools.SAVE, JsonObject(emptyMap())).message)
        assertEquals(listOf(FileTools.SAVE), fileCalls)
    }

    @Test
    fun `the phone server exposes both catalogs`() {
        val server = phoneToolServer { _, _ -> ToolOutcome(true, "unused") }.server
        val names = server.tools.keys.toList()

        assertEquals(
            PhoneTools.all.size + MemoryTools.all.size + NotesTools.all.size +
                ConversationTools.all.size + WeatherTools.all.size + FileTools.all.size,
            names.size,
        )
        assertEquals(names.size, names.toSet().size)
        assertTrue(names.containsAll(PhoneTools.all.map { it.name }))
        assertTrue(names.containsAll(MemoryTools.all.map { it.name }))
        assertTrue(names.containsAll(FileTools.all.map { it.name }))
        assertTrue(phoneServerInstructions.contains(MemoryTools.instructions))
        assertTrue(phoneServerInstructions.contains(FileTools.instructions))
    }

    @Test
    fun `remember, list, and forget round-trip through the tools`() = withDatabase { database ->
        val service = MemoryService(database)

        val remembered = service.call(
            "memory_remember",
            args("key" to "timezone", "value" to "Europe/Budapest"),
        )
        assertTrue(remembered.ok, remembered.message)

        val listed = service.call("memory_list", JsonObject(emptyMap()))
        assertTrue(listed.ok, listed.message)
        val entries = listed.data!!.jsonArray
        assertEquals(1, entries.size)

        assertTrue(service.call("memory_forget", args("key" to "timezone")).ok)

        val missing = service.call("memory_forget", args("key" to "timezone"))
        assertFalse(missing.ok)
        assertTrue(missing.message.contains("No memory with key"), missing.message)
    }

    @Test
    fun `invalid arguments are tool errors, not crashes`() = withDatabase { database ->
        val service = MemoryService(database)

        val blank = service.call("memory_remember", args("key" to " ", "value" to "x"))
        assertFalse(blank.ok)
        assertTrue(blank.message.contains("blank"), blank.message)

        val tooLong = service.call(
            "memory_remember",
            args("key" to "k".repeat(MemoryTools.MAX_KEY_LENGTH + 1), "value" to "x"),
        )
        assertFalse(tooLong.ok)
        assertTrue(tooLong.message.contains("${MemoryTools.MAX_KEY_LENGTH}"), tooLong.message)
    }

    @Test
    fun `memory values never reach the logs`() = withDatabase { database ->
        val root = LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME) as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        root.addAppender(appender)
        try {
            val service = MemoryService(database)
            val secret = "CARD-4242-UNIQUE"
            assertTrue(service.call("memory_remember", args("key" to "card", "value" to secret)).ok)
            assertTrue(service.call("memory_list", JsonObject(emptyMap())).ok)
            assertTrue(service.call("memory_forget", args("key" to "card")).ok)

            val leaked = appender.list.filter { event ->
                event.formattedMessage.contains(secret) || event.throwableProxy?.message?.contains(secret) == true
            }
            assertTrue(leaked.isEmpty(), leaked.joinToString("\n") { it.formattedMessage })
        } finally {
            root.detachAppender(appender)
            appender.stop()
        }
    }
}
