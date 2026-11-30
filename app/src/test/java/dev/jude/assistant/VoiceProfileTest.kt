package dev.jude.assistant

import dev.jude.assistant.voice.VoiceProfile
import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceProfileTest {

    @Test
    fun `language without an override uses the default voice`() {
        assertEquals("Nina", VoiceProfile.resolveVoice("Nina", emptyMap(), "en"))
        assertEquals("Nina", VoiceProfile.resolveVoice("Nina", emptyMap(), "hu"))
    }

    @Test
    fun `override wins for its language only`() {
        val overrides = mapOf("hu" to "Grace")
        assertEquals("Grace", VoiceProfile.resolveVoice("Adrian", overrides, "hu"))
        assertEquals("Adrian", VoiceProfile.resolveVoice("Adrian", overrides, "en"))
    }

    @Test
    fun `region suffix and case are ignored`() {
        val overrides = mapOf("en" to "Oliver")
        assertEquals("Oliver", VoiceProfile.resolveVoice("Adrian", overrides, "EN-us"))
        assertEquals("Oliver", VoiceProfile.resolveVoice("Adrian", overrides, " en-GB "))
    }

    @Test
    fun `blank default falls back to Adrian`() {
        assertEquals(VoiceProfile.DEFAULT_VOICE, VoiceProfile.resolveVoice(" ", emptyMap(), "en"))
    }

    @Test
    fun `blank override falls back to the default`() {
        assertEquals("Maya", VoiceProfile.resolveVoice("Maya", mapOf("en" to ""), "en"))
    }

    @Test
    fun `speed clamps to the Soniox range`() {
        assertEquals(0.7f, VoiceProfile.clampSpeed(0.1f))
        assertEquals(1.3f, VoiceProfile.clampSpeed(2f))
        assertEquals(1.05f, VoiceProfile.clampSpeed(1.05f))
        assertEquals(1f, VoiceProfile.clampSpeed(Float.NaN))
    }

    @Test
    fun `speed label shows two decimals`() {
        assertEquals("1.00×", VoiceProfile.speedLabel(1f))
        assertEquals("1.25×", VoiceProfile.speedLabel(1.25f))
    }

    @Test
    fun `catalog contains the default voice`() {
        assertEquals(true, VoiceProfile.known(VoiceProfile.DEFAULT_VOICE))
    }
}
