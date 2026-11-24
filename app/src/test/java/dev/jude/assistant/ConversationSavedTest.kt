package dev.jude.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConversationSavedTest {

    @Test
    fun `every user-visible value round-trips through the map`() {
        val saved = ConversationSaved(
            activeConversationId = "conv-9",
            assistantState = AssistantState.ERROR,
            partial = "half a sentence",
            busyStatus = "Checking your phone",
            textMode = true,
            devTestsShown = true,
            backendReachable = false,
            offlineBlocked = true,
            error = "Laptop offline",
            notice = "Nothing heard",
            attachment = AttachmentMeta(
                name = "receipt.pdf",
                mime = "application/pdf",
                size = 12_345L,
                id = "content-hash",
            ),
        )

        assertEquals(saved, ConversationSaved.fromMap(saved.toMap()))
    }

    @Test
    fun `an empty bundle is a fresh start`() {
        assertNull(ConversationSaved.fromMap(emptyMap()))
    }

    @Test
    fun `missing optional values fall back without failing`() {
        val restored = ConversationSaved.fromMap(mapOf(ConversationSaved.KEY_STATE to "IDLE"))

        assertEquals(AssistantState.IDLE, restored?.assistantState)
        assertNull(restored?.activeConversationId)
        assertNull(restored?.attachment)
        assertEquals(false, restored?.textMode)
        assertEquals(false, restored?.offlineBlocked)
        assertNull(restored?.backendReachable)
    }

    @Test
    fun `an unknown state name opens the screen idle`() {
        val restored = ConversationSaved.fromMap(mapOf(ConversationSaved.KEY_STATE to "TELEPORTING"))
        assertEquals(AssistantState.IDLE, restored?.assistantState)
    }

    @Test
    fun `the map stores only primitives so a Bundle can hold it`() {
        val values = ConversationSaved(
            activeConversationId = "conv-1",
            backendReachable = true,
            attachment = AttachmentMeta("a.png", null, 4L, null),
        ).toMap()

        assertTrue(values.values.all { it is String || it is Boolean || it is Int || it is Long })
        assertTrue(ConversationSaved.KEY_ATTACHMENT_ID !in values)
    }
}
