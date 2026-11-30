package dev.jude.assistant

import dev.jude.assistant.voice.HANDS_FREE_GATE_TIMEOUT_MS
import dev.jude.assistant.voice.TAP_GATE_TIMEOUT_MS
import dev.jude.assistant.voice.VoiceTurnOrigin
import dev.jude.assistant.voice.gateTimeoutMs
import org.junit.Assert.assertEquals
import org.junit.Test

/** The silent-wait timeout: a tap keeps its old 15 s, hands-free and barge-in use the quiet 8 s. */
class VoiceIdleTimeoutTest {

    @Test
    fun `a tapped turn keeps the original fifteen second wait`() {
        assertEquals(15_000L, TAP_GATE_TIMEOUT_MS)
        assertEquals(TAP_GATE_TIMEOUT_MS, gateTimeoutMs(VoiceTurnOrigin.TAP))
    }

    @Test
    fun `hands-free and barge-in turns close after eight seconds`() {
        assertEquals(8_000L, HANDS_FREE_GATE_TIMEOUT_MS)
        assertEquals(HANDS_FREE_GATE_TIMEOUT_MS, gateTimeoutMs(VoiceTurnOrigin.HANDS_FREE))
        assertEquals(HANDS_FREE_GATE_TIMEOUT_MS, gateTimeoutMs(VoiceTurnOrigin.BARGE_IN))
    }
}
