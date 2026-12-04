package dev.jude.assistant

import dev.jude.assistant.capture.AttachmentLimits
import dev.jude.assistant.capture.CaptureStaging
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureStagingTest {

    @Test
    fun `blank paths and duplicates are dropped`() {
        val staged = CaptureStaging.read(
            text = "  hello  ",
            imagePaths = listOf(" /tmp/a.jpg ", "", "/tmp/a.jpg", "/tmp/b.png"),
        )

        assertEquals("hello", staged.text)
        assertEquals(listOf("/tmp/a.jpg", "/tmp/b.png"), staged.imagePaths)
        assertFalse(staged.isEmpty)
    }

    @Test
    fun `no text and no image is empty`() {
        assertTrue(CaptureStaging.read(null, null).isEmpty)
        assertTrue(CaptureStaging.read("  ", emptyList()).isEmpty)
    }

    @Test
    fun `staged text joins a draft that is already typed`() {
        assertEquals("shared", CaptureStaging.combineText("", "shared"))
        assertEquals("draft", CaptureStaging.combineText("draft", ""))
        assertEquals("draft shared", CaptureStaging.combineText("draft", "shared"))
        assertEquals("draft shared", CaptureStaging.combineText("draft ", "shared"))
    }

    @Test
    fun `staged images are capped like a multi image share`() {
        val paths = (0 until 10).map { "/tmp/$it.jpg" }
        val staged = CaptureStaging.read(null, paths)

        assertEquals(AttachmentLimits.MAX_SHARE_IMAGES, staged.imagePaths.size)
    }

    @Test
    fun `a pending capture is claimed exactly once`() {
        val staged = CaptureStaging.read(null, listOf("/tmp/shot.png"))
        CaptureStaging.putPending(staged)

        assertEquals(staged, CaptureStaging.takePending())
        assertNull(CaptureStaging.takePending())
    }

    @Test
    fun `an empty hand-off never replaces a pending capture`() {
        val staged = CaptureStaging.read(null, listOf("/tmp/shot.png"))
        CaptureStaging.putPending(staged)
        CaptureStaging.putPending(CaptureStaging.read(null, null))

        assertEquals(staged, CaptureStaging.takePending())
    }
}
