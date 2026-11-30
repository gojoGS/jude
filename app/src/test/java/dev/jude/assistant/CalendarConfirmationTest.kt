package dev.jude.assistant

import dev.jude.assistant.actions.ActionCopy
import dev.jude.contracts.JudeJson
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test


class CalendarConfirmationTest {

    private fun request(json: String) =
        ActionCopy.confirmation("delete_event", JudeJson.parseToJsonElement(json) as JsonObject)

    @Test
    fun `a single occurrence sheet names the scope and the missing undo`() {
        val request = request(
            """{"id":7,"title":"Standup","scope":"single","instanceStart":1769936400000}""",
        )

        assertEquals("Delete \"Standup\"", request.title)
        assertTrue(request.summary.contains("Only one occurrence"))
        assertTrue(
            request.fields.any { it.label == "Scope" && it.value == "One occurrence only" },
        )
        assertTrue(request.fields.any { it.label == "Occurrence" })
        assertTrue(request.note.contains("cannot put it back"))
    }

    @Test
    fun `a whole-event sheet keeps the 24-hour undo note`() {
        val request = request("""{"id":7,"title":"Standup","scope":"all"}""")

        assertTrue(request.fields.any { it.label == "Scope" && it.value == "Whole event" })
        assertTrue(request.note.contains("reversible for 24 hours"))
    }
}
