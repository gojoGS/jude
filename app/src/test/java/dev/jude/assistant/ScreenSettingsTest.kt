package dev.jude.assistant

import dev.jude.assistant.capture.ScreenSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenSettingsTest {

    private val packageName = "dev.jude.assistant"
    private val className = "dev.jude.assistant.capture.ScreenReaderService"

    @Test
    fun `system service list is split on colons`() {
        assertEquals(
            listOf("dev.jude.assistant/.ScreenReaderService", "com.other/.Service"),
            ScreenSettings.serviceEntries(
                " dev.jude.assistant/.ScreenReaderService : com.other/.Service ",
            ),
        )
        assertEquals(emptyList<String>(), ScreenSettings.serviceEntries(null))
    }

    @Test
    fun `full and short flattened names both match`() {
        assertTrue(
            ScreenSettings.matchesService(
                "dev.jude.assistant/dev.jude.assistant.capture.ScreenReaderService",
                packageName,
                className,
            ),
        )
        assertTrue(
            ScreenSettings.matchesService(
                "dev.jude.assistant/.capture.ScreenReaderService",
                packageName,
                className,
            ),
        )
    }

    @Test
    fun `another package or class does not match`() {
        assertFalse(
            ScreenSettings.matchesService(
                "dev.jude.assistant/.ScreenCaptureService",
                packageName,
                className,
            ),
        )
        assertFalse(
            ScreenSettings.matchesService(
                "com.other/.ScreenReaderService",
                packageName,
                className,
            ),
        )
        assertFalse(ScreenSettings.matchesService("garbage", packageName, className))
    }
}
