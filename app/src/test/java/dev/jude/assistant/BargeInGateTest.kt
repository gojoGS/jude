package dev.jude.assistant

import dev.jude.assistant.voice.BargeInGate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The barge-in self-hearing guard: the playback-onset window, the sustained-speech bar, the
 * stricter bar without echo cancellation, and the once-only confirmation.
 */
class BargeInGateTest {

    private fun feed(gate: BargeInGate, frames: Int, startAt: Long): Boolean {
        var fired = false
        repeat(frames) { index ->
            fired = gate.onFrame(true, startAt + index * 32L) || fired
        }
        return fired
    }

    @Test
    fun `speech inside the playback-onset guard is never a barge-in`() {
        val gate = BargeInGate(aecAvailable = true)

        assertFalse(feed(gate, frames = 12, startAt = 0))
        assertFalse(gate.fired)
    }

    @Test
    fun `with echo cancellation a three hundred millisecond streak confirms`() {
        val gate = BargeInGate(aecAvailable = true)

        assertFalse(feed(gate, frames = 9, startAt = 400))
        assertTrue(gate.onFrame(true, 400 + 9 * 32L))
        assertTrue(gate.fired)
    }

    @Test
    fun `the gate confirms once per playback`() {
        val gate = BargeInGate(aecAvailable = true)
        feed(gate, frames = 10, startAt = 400)

        assertFalse(gate.onFrame(true, 4_000))
        assertFalse(gate.onFrame(true, 4_100))
    }

    @Test
    fun `silence resets the speech streak`() {
        val gate = BargeInGate(aecAvailable = true)
        feed(gate, frames = 8, startAt = 400)

        assertFalse(gate.onFrame(false, 800))
        assertFalse(feed(gate, frames = 8, startAt = 900))
        assertFalse(gate.fired)
    }

    @Test
    fun `without echo cancellation the streak must be longer`() {
        val gate = BargeInGate(aecAvailable = false)

        assertFalse(feed(gate, frames = 15, startAt = 400))
        assertTrue(gate.onFrame(true, 400 + 15 * 32L))
    }

    @Test
    fun `the keep window covers the confirmed streak and its onset`() {
        val withAec = BargeInGate(aecAvailable = true)
        val withoutAec = BargeInGate(aecAvailable = false)

        assertEquals(BargeInGate.SUSTAINED_FRAMES + BargeInGate.PRE_ROLL_MARGIN_FRAMES, withAec.keepFrames)
        assertEquals(
            BargeInGate.SUSTAINED_FRAMES_WITHOUT_AEC + BargeInGate.PRE_ROLL_MARGIN_FRAMES,
            withoutAec.keepFrames,
        )
    }
}
