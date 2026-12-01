package dev.jude.assistant.actions

import dev.jude.contracts.ConfirmationResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionCopyTest {

    @Test
    fun `a memory suggestion chip carries the queued id, key, and value`() {
        val chip = ActionCopy.memorySuggestionChip(7L, "sister's birthday", "May 3")

        val suggestion = requireNotNull(chip.suggestion)
        assertEquals(7L, suggestion.id)
        assertEquals("sister's birthday", suggestion.key)
        assertEquals("May 3", suggestion.value)
        assertEquals("sister's birthday", chip.text)
        assertEquals(true, chip.ok)
    }

    @Test
    fun `an unanswered confirmation is not a declined chip`() {
        val chip = ActionCopy.chip(
            ActionEvent(
                tool = "request_confirmation",
                ok = true,
                message = "The user did not answer \"File a bug report\".",
                data = ToolPayloads.encodeResult(
                    ConfirmationResult(
                        allowed = false,
                        declined = false,
                        title = "File a bug report",
                    ),
                ),
            ),
        )!!

        assertEquals("Not answered \u00b7 File a bug report", chip.text)
        assertFalse(chip.ok)
        assertTrue(chip.detail!!.note.contains("not answered"))
    }
}
