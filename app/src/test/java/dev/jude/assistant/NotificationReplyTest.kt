package dev.jude.assistant

import dev.jude.assistant.actions.NotificationReply
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** RemoteInput argument rules only; sending itself needs a device and a real notification. */
class NotificationReplyTest {

    @Test
    fun `a key and non-blank text are accepted and trimmed`() {
        val result = NotificationReply.validate("  key-1  ", "  running late  ")

        assertEquals(NotificationReply.Validation.Valid("key-1", "running late"), result)
    }

    @Test
    fun `a blank key is refused`() {
        assertTrue(NotificationReply.validate("   ", "hi") is NotificationReply.Validation.Invalid)
    }

    @Test
    fun `a blank text is refused`() {
        assertTrue(NotificationReply.validate("key", "   ") is NotificationReply.Validation.Invalid)
    }

    @Test
    fun `five hundred characters are allowed and five hundred and one are not`() {
        assertEquals(
            NotificationReply.Validation.Valid("key", "a".repeat(NotificationReply.MAX_TEXT)),
            NotificationReply.validate("key", "a".repeat(NotificationReply.MAX_TEXT)),
        )
        assertTrue(
            NotificationReply.validate("key", "a".repeat(NotificationReply.MAX_TEXT + 1))
                is NotificationReply.Validation.Invalid,
        )
    }

    @Test
    fun `an over-long key is refused`() {
        assertTrue(
            NotificationReply.validate("k".repeat(NotificationReply.MAX_KEY + 1), "hi")
                is NotificationReply.Validation.Invalid,
        )
    }
}
