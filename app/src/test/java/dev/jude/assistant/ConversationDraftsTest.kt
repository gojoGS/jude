package dev.jude.assistant

import dev.jude.assistant.conversation.ConversationDrafts
import org.junit.Assert.assertEquals
import org.junit.Test

/** The pure row preview for a saved composer draft; storage needs a context and is not covered. */
class ConversationDraftsTest {

    @Test
    fun `preview keeps the first non-blank line with its whitespace collapsed`() {
        assertEquals(
            "buy milk",
            ConversationDrafts.preview("  buy   milk\nand eggs\n"),
        )
        assertEquals(
            "second line wins",
            ConversationDrafts.preview("\n\n  second   line wins  \nthird"),
        )
    }

    @Test
    fun `preview cuts a long line at the cap and marks the cut`() {
        val long = "a".repeat(60)

        val preview = ConversationDrafts.preview(long)

        assertEquals(41, preview.length)
        assertEquals("a".repeat(40) + "…", preview)
        assertEquals("ab…", ConversationDrafts.preview("abcdef", maxChars = 2))
    }

    @Test
    fun `preview of blank text is empty`() {
        assertEquals("", ConversationDrafts.preview(""))
        assertEquals("", ConversationDrafts.preview("  \n\t "))
    }

    @Test
    fun `a draft shorter than the cap is shown whole`() {
        assertEquals("hello", ConversationDrafts.preview("hello"))
    }
}
