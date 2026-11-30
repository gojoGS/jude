package dev.jude.assistant

import dev.jude.assistant.capture.AttachmentLimits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AttachmentLimitsTest {

    @Test
    fun `the cap matches the backend eight megabyte limit`() {
        assertEquals(8L * 1024 * 1024, AttachmentLimits.MAX_BYTES)
    }

    @Test
    fun `one byte and exactly the cap are accepted`() {
        assertTrue(AttachmentLimits.withinCap(1L))
        assertTrue(AttachmentLimits.withinCap(AttachmentLimits.MAX_BYTES))
    }

    @Test
    fun `empty and oversized attachments are rejected`() {
        assertFalse(AttachmentLimits.withinCap(0L))
        assertFalse(AttachmentLimits.tooLarge(AttachmentLimits.MAX_BYTES))
        assertTrue(AttachmentLimits.tooLarge(AttachmentLimits.MAX_BYTES + 1))
        assertFalse(AttachmentLimits.withinCap(AttachmentLimits.MAX_BYTES + 1))
    }

    @Test
    fun `a share carries at most five images`() {
        assertEquals(5, AttachmentLimits.MAX_SHARE_IMAGES)
    }
}
