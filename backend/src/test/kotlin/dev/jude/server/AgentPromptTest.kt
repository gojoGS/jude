package dev.jude.server

import dev.jude.contracts.ConversationTools
import dev.jude.contracts.FileTools
import dev.jude.contracts.MemoryTools
import dev.jude.contracts.PhoneTools
import dev.jude.contracts.WeatherTools
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The persona ships with the backend, so it silently drifts from the tool catalogs unless a test
 * reads the template and compares the two. Every name asserted here must also exist in the
 * contracts catalog, which makes a rename fail loudly instead of leaving a dead prompt sentence.
 */
class AgentPromptTest {

    private val prompt: String by lazy {
        val agent = (Workspace.template()["agents"] as JsonObject)["jude"] as JsonObject
        (agent["system"] as? JsonPrimitive)?.contentOrNull.orEmpty()
    }

    private val catalogNames: Set<String> by lazy {
        (PhoneTools.all + MemoryTools.all + ConversationTools.all + WeatherTools.all + FileTools.all)
            .map { it.name }
            .toSet()
    }

    @Test
    fun `the persona names the shipped tools and every name exists in the catalog`() {
        val named = listOf(
            "weather",
            "memory_suggest",
            "memory_remember",
            "reminder_add",
            "reminder_list",
            "reminder_update",
            "reminder_done",
            "conversation_search",
            "automation_create",
            "automation_list",
            "automation_pause",
            "automation_update",
            "automation_delete",
            "file_save",
        )
        for (name in named) {
            assertTrue("persona must name $name", prompt.contains(name))
            assertTrue("$name must exist in the contracts catalog", catalogNames.contains(name))
        }
        for (name in listOf("set_timer", "set_alarm", "cancel_reminder")) {
            assertTrue("persona must keep $name for timers and alarms", prompt.contains(name))
            assertTrue("$name must exist in the contracts catalog", catalogNames.contains(name))
        }
    }

    @Test
    fun `the persona is a personal assistant, not a coding agent`() {
        assertTrue(prompt.contains("personal assistant"))
        assertTrue(prompt.contains("not a coding assistant"))
        assertTrue(prompt.contains("not invoked as a coding agent"))
        assertFalse(prompt.contains("one to three short sentences"))
    }

    @Test
    fun `weather routes to the weather tool and not to websearch`() {
        val websearch = prompt
            .substringAfter("You can use the websearch tool", "")
            .substringBefore('.')
        assertTrue("the prompt must still describe websearch", websearch.isNotBlank())
        assertFalse("websearch must not advertise weather: $websearch", websearch.contains("weather"))
        assertTrue(prompt.contains("use the weather tool"))
        assertTrue(prompt.contains("umbrella"))
    }

    @Test
    fun `memory suggestions are separate from an explicit remember request`() {
        assertTrue(prompt.contains("memory_suggest when the user shares a durable fact"))
        assertTrue(prompt.contains("without explicitly asking you to remember it"))
        assertTrue(
            prompt.contains(
                "memory_remember, memory_forget, and memory_list only when the user explicitly asks",
            ),
        )
        assertTrue(prompt.contains("Never store passwords"))
    }

    @Test
    fun `automations are created, listed, paused, updated, and deleted by name`() {
        assertTrue(prompt.contains("call automation_list before saying one exists"))
        assertTrue(prompt.contains("automation_create, automation_list, automation_pause"))
        assertTrue(prompt.contains("automation_update, and automation_delete"))
    }
}
