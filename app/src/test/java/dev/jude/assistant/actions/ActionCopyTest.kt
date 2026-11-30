package dev.jude.assistant.actions

import org.junit.Assert.assertEquals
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
}
