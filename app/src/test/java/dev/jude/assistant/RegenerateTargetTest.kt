package dev.jude.assistant

import dev.jude.assistant.actions.ActionChip
import dev.jude.assistant.conversation.AttachmentMeta
import dev.jude.assistant.conversation.Message
import dev.jude.assistant.conversation.RegenerateTargets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test


class RegenerateTargetTest {

    private val attachment = AttachmentMeta("report.pdf", "application/pdf", 2048L, "att-1")

    private fun messages() = listOf(
        Message(id = 0, fromUser = true, text = "hello", attachment = attachment),
        Message(id = 1, fromUser = false, text = "first reply"),
        Message(id = 2, fromUser = false, text = "", chip = ActionChip("Opened app", true)),
        Message(id = 3, fromUser = true, text = "second question"),
        Message(id = 4, fromUser = false, text = "second reply"),
    )

    @Test
    fun `assistant bubble finds the preceding user turn`() {
        val target = RegenerateTargets.find(messages(), assistantId = 4)

        assertEquals("second question", target?.userText)
        assertNull(target?.attachment)
        assertEquals(1, target?.assistantOrdinalFromEnd)
    }

    @Test
    fun `earlier assistant bubble keeps its position from the end`() {
        val target = RegenerateTargets.find(messages(), assistantId = 1)

        assertEquals("hello", target?.userText)
        assertEquals("att-1", target?.attachment?.id)
        assertEquals(2, target?.assistantOrdinalFromEnd)
    }

    @Test
    fun `user, action, and missing messages are not regenerable`() {
        assertNull(RegenerateTargets.find(messages(), assistantId = 0))
        assertNull(RegenerateTargets.find(messages(), assistantId = 2))
        assertNull(RegenerateTargets.find(messages(), assistantId = 99))
    }

    @Test
    fun `an assistant turn without an earlier user turn is skipped`() {
        val orphan = listOf(Message(id = 0, fromUser = false, text = "hello"))

        assertNull(RegenerateTargets.find(orphan, assistantId = 0))
    }
}
