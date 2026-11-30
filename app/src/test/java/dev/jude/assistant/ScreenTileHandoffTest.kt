package dev.jude.assistant

import dev.jude.assistant.capture.ScreenCaptureResult
import dev.jude.assistant.capture.ScreenCaptureStatus
import dev.jude.assistant.capture.ScreenTileHandoff
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ScreenTileHandoffTest {

    private val captured = ScreenCaptureResult(
        status = ScreenCaptureStatus.CAPTURED,
        appLabel = "Chrome",
        packageName = "com.android.chrome",
        text = "Visible text",
    )

    @Before
    fun reset() = ScreenTileHandoff.clear()

    @Test
    fun `a staged capture is only consumed by a claimed launch`() {
        ScreenTileHandoff.stage(captured)

        assertNull(ScreenTileHandoff.consume())
        assertTrue(ScreenTileHandoff.claimLaunch())
        assertEquals(captured, ScreenTileHandoff.consume())
        assertNull(ScreenTileHandoff.consume())
    }

    @Test
    fun `clearing drops the staged capture and its claim`() {
        ScreenTileHandoff.stage(captured)
        ScreenTileHandoff.claimLaunch()

        ScreenTileHandoff.clear()

        assertFalse(ScreenTileHandoff.claimLaunch())
        assertNull(ScreenTileHandoff.consume())
    }

    @Test
    fun `a disabled or disconnected tile never captures`() {
        assertEquals(
            ScreenTileHandoff.Gate.DISABLED,
            ScreenTileHandoff.gate(enabled = false, connected = false),
        )
        assertEquals(
            ScreenTileHandoff.Gate.NO_ACCESS,
            ScreenTileHandoff.gate(enabled = true, connected = false),
        )
        assertEquals(
            ScreenTileHandoff.Gate.CAPTURE,
            ScreenTileHandoff.gate(enabled = true, connected = true),
        )
    }

    @Test
    fun `the refusal notice is shown once`() {
        ScreenTileHandoff.postNotice(ScreenTileHandoff.Notice.NO_ACCESS)

        assertEquals(ScreenTileHandoff.Notice.NO_ACCESS, ScreenTileHandoff.consumeNotice())
        assertNull(ScreenTileHandoff.consumeNotice())
    }
}
