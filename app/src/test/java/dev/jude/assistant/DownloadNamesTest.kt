package dev.jude.assistant

import dev.jude.assistant.capture.DownloadNames
import dev.jude.assistant.conversation.AttachmentMeta
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadNamesTest {

    private val cached = File("abc123.pdf")

    @Test
    fun `keeps a display name that already has an extension`() {
        val name = DownloadNames.forAttachment(
            AttachmentMeta(name = "concert-ticket.pdf", mime = "application/pdf"),
            cached,
        )

        assertEquals("concert-ticket.pdf", name)
    }

    @Test
    fun `adds the cached suffix when the display name has none`() {
        val name = DownloadNames.forAttachment(
            AttachmentMeta(name = "concert ticket", mime = "application/pdf"),
            cached,
        )

        assertEquals("concert ticket.pdf", name)
    }

    @Test
    fun `falls back to the attachment id when the name is blank`() {
        val id = "a".repeat(64)
        val name = DownloadNames.forAttachment(
            AttachmentMeta(name = "", mime = "application/pdf", id = id),
            cached,
        )

        assertEquals("aaaaaaaaaaaa.pdf", name)
    }

    @Test
    fun `strips path separators before the name reaches Downloads`() {
        val name = DownloadNames.forAttachment(
            AttachmentMeta(name = "../secret.pdf", mime = "application/pdf"),
            cached,
        )

        assertEquals("secret.pdf", name)
    }
}
