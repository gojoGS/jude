package dev.jude.assistant

import dev.jude.assistant.voice.VoiceEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceEntryTest {

    @Test
    fun `talk action is a voice entry`() {
        assertTrue(VoiceEntry.isVoiceEntry(VoiceEntry.ACTION_TALK, false))
    }

    @Test
    fun `assistant gesture extra is a voice entry`() {
        assertTrue(VoiceEntry.isVoiceEntry(null, true))
    }

    @Test
    fun `a plain launcher tap is not a voice entry`() {
        assertFalse(VoiceEntry.isVoiceEntry(null, false))
        assertFalse(VoiceEntry.isVoiceEntry("android.intent.action.MAIN", false))
    }

    @Test
    fun `entry points use distinct pending intent request codes`() {
        val codes = listOf(VoiceEntry.REQUEST_CODE_TILE, VoiceEntry.REQUEST_CODE_WIDGET)
        assertEquals(codes.size, codes.toSet().size)
    }
}
