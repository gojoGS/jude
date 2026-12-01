package dev.jude.assistant.actions

import dev.jude.assistant.conversation.DetailFact
import dev.jude.contracts.ToolField
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ConfirmationEventsTest {

    private val request = ConfirmationRequest(
        title = "Change a calendar event",
        summary = "The event is changed on this phone's calendar.",
        kind = "Calendar",
        fields = listOf(DetailFact("Event", "Dentist"), DetailFact("New start", "09:00")),
        note = "Changes every occurrence.",
        allowLabel = "Save",
    )

    @Test
    fun `a decline keeps the sheet fields and marks the result`() {
        val result = ConfirmationEvents.declinedResult(request)

        assertFalse(result.allowed)
        assertTrue(result.declined)
        assertEquals("Change a calendar event", result.title)
        assertEquals(listOf(ToolField("Event", "Dentist"), ToolField("New start", "09:00")), result.fields)
    }

    @Test
    fun `a decline becomes one declined chip with its detail`() {
        val result = ConfirmationEvents.declinedResult(request)
        val chip = ActionCopy.chip(ConfirmationEvents.declinedEvent(request, result))!!

        assertEquals("Declined · Change a calendar event", chip.text)
        assertFalse(chip.ok)
        assertEquals("Dentist", chip.detail?.fields?.first()?.value)
    }
}
