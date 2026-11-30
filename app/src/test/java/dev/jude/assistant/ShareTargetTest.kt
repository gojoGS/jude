package dev.jude.assistant

import dev.jude.assistant.capture.AttachmentLimits
import dev.jude.assistant.platform.ShareTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareTargetTest {

    @Test
    fun `a single image share keeps its caption`() {
        val content = ShareTarget.read(
            action = ShareTarget.ACTION_SEND,
            type = "image/jpeg",
            text = "  look at this  ",
            stream = "content://media/picker/1",
            streams = null,
        )

        assertEquals("look at this", content.text)
        assertEquals(listOf("content://media/picker/1"), content.imageUris)
    }

    @Test
    fun `a plain text share has no images`() {
        val content = ShareTarget.read(
            action = ShareTarget.ACTION_SEND,
            type = "text/plain",
            text = "https://example.com",
            stream = null,
            streams = null,
        )

        assertEquals("https://example.com", content.text)
        assertTrue(content.imageUris.isEmpty())
        assertFalse(content.isEmpty)
    }

    @Test
    fun `multiple images are deduped and capped`() {
        val streams = (0 until 8).map { "content://image/$it" } + listOf("content://image/0")
        val content = ShareTarget.read(
            action = ShareTarget.ACTION_SEND_MULTIPLE,
            type = "image/*",
            text = null,
            stream = null,
            streams = streams,
        )

        assertEquals(AttachmentLimits.MAX_SHARE_IMAGES, content.imageUris.size)
        assertEquals("content://image/0", content.imageUris.first())
        assertEquals("content://image/4", content.imageUris.last())
    }

    @Test
    fun `unreadable or non image streams are dropped`() {
        val content = ShareTarget.read(
            action = ShareTarget.ACTION_SEND_MULTIPLE,
            type = "image/*",
            text = null,
            stream = null,
            streams = listOf(
                "javascript:alert(1)",
                "content://image/1",
                "",
                "https://example.com/a.png",
            ),
        )

        assertEquals(listOf("content://image/1"), content.imageUris)
    }

    @Test
    fun `multiple plain text shares ignore streams`() {
        val content = ShareTarget.read(
            action = ShareTarget.ACTION_SEND_MULTIPLE,
            type = "text/plain",
            text = "hello",
            stream = null,
            streams = listOf("content://image/1"),
        )

        assertEquals("hello", content.text)
        assertTrue(content.imageUris.isEmpty())
    }

    @Test
    fun `an unknown action stages nothing`() {
        val content = ShareTarget.read(
            action = "android.intent.action.VIEW",
            type = "image/png",
            text = "text",
            stream = "content://image/1",
            streams = null,
        )

        assertTrue(content.isEmpty)
    }

    @Test
    fun `an image stream without a declared type is still accepted`() {
        val content = ShareTarget.read(
            action = ShareTarget.ACTION_SEND,
            type = null,
            text = null,
            stream = "content://image/1",
            streams = null,
        )

        assertEquals(listOf("content://image/1"), content.imageUris)
    }

    @Test
    fun `mime mapping normalizes image extensions`() {
        assertEquals("jpg", ShareTarget.extensionForMime("image/jpeg"))
        assertEquals("jpg", ShareTarget.extensionForMime("IMAGE/JPG"))
        assertEquals("png", ShareTarget.extensionForMime("image/png"))
        assertEquals("img", ShareTarget.extensionForMime("application/pdf"))
        assertEquals("img", ShareTarget.extensionForMime(null))
    }
}
