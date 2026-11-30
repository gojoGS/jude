package dev.jude.assistant

import dev.jude.assistant.capture.AttachmentLimits
import dev.jude.assistant.capture.CaptureNaming
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CaptureNamingTest {

    @Test
    fun `photo and screenshot names carry their format`() {
        assertEquals("photo-1700000000000.jpg", CaptureNaming.photo(1_700_000_000_000L))
        assertEquals("screenshot-1700000000000.png", CaptureNaming.screenshot(1_700_000_000_000L))
    }

    @Test
    fun `shared images keep a normalized extension`() {
        assertEquals("share-42-0.png", CaptureNaming.sharedImage(42L, 0, ".PNG"))
        assertEquals("share-42-1.webp", CaptureNaming.sharedImage(42L, 1, "webp"))
        assertEquals("share-42-2.img", CaptureNaming.sharedImage(42L, 2, ""))
    }

    @Test
    fun `the share index never escapes the image limit`() {
        assertEquals("share-42-0.jpg", CaptureNaming.sharedImage(42L, -3, "jpg"))
        assertEquals(
            "share-42-${AttachmentLimits.MAX_SHARE_IMAGES - 1}.jpg",
            CaptureNaming.sharedImage(42L, 99, "jpg"),
        )
    }

    @Test
    fun `only Jude capture names are recognized for cleanup`() {
        assertTrue(CaptureNaming.isCaptureName("photo-1.jpg"))
        assertTrue(CaptureNaming.isCaptureName("screenshot-1.png"))
        assertTrue(CaptureNaming.isCaptureName("share-1-0.jpg"))
        assertFalse(CaptureNaming.isCaptureName("holiday.jpg"))
        assertFalse(CaptureNaming.isCaptureName(""))
    }
}
