package dev.jude.assistant.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The pre-roll flush must stop at the first frame the stream no longer wants (#56). */
class VoiceCaptureDrainTest {

    @Test
    fun `every frame is sent oldest-first when the stream stays open`() {
        val frames = ArrayDeque(listOf(byteArrayOf(1), byteArrayOf(2), byteArrayOf(3)))
        val sent = mutableListOf<Byte>()

        val result = drainPreRoll(frames) {
            sent += it.single()
            SendResult.Sent
        }

        assertEquals(SendResult.Sent, result)
        assertEquals(listOf<Byte>(1, 2, 3), sent)
        assertTrue(frames.isEmpty())
    }

    @Test
    fun `a closed stream stops the flush and leaves the rest unsent`() {
        val frames = ArrayDeque(listOf(byteArrayOf(1), byteArrayOf(2), byteArrayOf(3)))
        val sent = mutableListOf<Byte>()

        val result = drainPreRoll(frames) {
            sent += it.single()
            if (it.single() == 2.toByte()) SendResult.Closed else SendResult.Sent
        }

        assertEquals(SendResult.Closed, result)
        assertEquals(listOf<Byte>(1, 2), sent)
        assertTrue("frames after the close are dropped", frames.isEmpty())
    }

    @Test
    fun `a failed send stops the flush and is surfaced`() {
        val frames = ArrayDeque(listOf(byteArrayOf(1), byteArrayOf(2)))
        val sent = mutableListOf<Byte>()

        val result = drainPreRoll(frames) {
            sent += it.single()
            SendResult.Failed
        }

        assertEquals(SendResult.Failed, result)
        assertEquals(listOf<Byte>(1), sent)
    }

    @Test
    fun `an empty ring reports success without calling the sink`() {
        var calls = 0

        val result = drainPreRoll(ArrayDeque()) {
            calls++
            SendResult.Sent
        }

        assertEquals(SendResult.Sent, result)
        assertEquals(0, calls)
    }
}
