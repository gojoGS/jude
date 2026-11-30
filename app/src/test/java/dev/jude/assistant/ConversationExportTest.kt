package dev.jude.assistant

import dev.jude.assistant.conversation.ActionDetail
import dev.jude.assistant.conversation.AttachmentMeta
import dev.jude.assistant.conversation.ConversationExport
import dev.jude.assistant.conversation.StoredChip
import dev.jude.assistant.conversation.StoredMessage
import java.util.Locale
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test


class ConversationExportTest {

    private val utc = TimeZone.getTimeZone("UTC")

    @Test
    fun `transcript labels roles and includes the available timestamp`() {
        val text = ConversationExport.build(
            title = "Groceries",
            updatedAt = 1_700_000_000_000L,
            messages = listOf(
                StoredMessage(fromUser = true, text = "Buy milk"),
                StoredMessage(fromUser = false, text = "Added milk to the list."),
            ),
            locale = Locale.US,
            timeZone = utc,
        )

        assertEquals(
            """
            Groceries
            Updated 2023-11-14 22:13

            You:
            Buy milk

            Jude:
            Added milk to the list.
            """.trimIndent() + "\n",
            text,
        )
    }

    @Test
    fun `attachments and action badges become readable lines`() {
        val text = ConversationExport.build(
            title = "Report",
            updatedAt = 0L,
            messages = listOf(
                StoredMessage(
                    fromUser = true,
                    text = "",
                    attachment = AttachmentMeta("report.pdf", "application/pdf", 2048L),
                ),
                StoredMessage(
                    fromUser = false,
                    text = "",
                    chip = StoredChip("Created reminder", true, ActionDetail(summary = "In 10 minutes")),
                ),
                StoredMessage(
                    fromUser = false,
                    text = "",
                    chip = StoredChip("Opened camera", false),
                ),
            ),
            locale = Locale.US,
            timeZone = utc,
        )

        assertTrue(text.startsWith("Report\n\n"))
        assertTrue(text.contains("You:\n[Attachment: report.pdf, application/pdf]"))
        assertTrue(text.contains("Action (done): Created reminder — In 10 minutes"))
        assertTrue(text.contains("Action (failed): Opened camera"))
        assertFalse(text.contains("Updated"))
    }

    @Test
    fun `blank title and empty messages still produce a transcript`() {
        val text = ConversationExport.build("  ", 0L, emptyList(), Locale.US, utc)

        assertEquals("Conversation\n", text)
    }
}
