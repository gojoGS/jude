package dev.jude.assistant

import dev.jude.assistant.voice.HandsFreeConditions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The hands-free reopen conditions: every one of them, in the order they are reported. */
class HandsFreeConditionsTest {

    private fun allowed() = HandsFreeConditions(
        enabled = true,
        screenResumed = true,
        replyFromVoice = true,
        dictating = false,
        textMode = false,
        readbackEnabled = true,
        error = false,
        busy = false,
        backendReachable = true,
        playbackComplete = true,
    )

    @Test
    fun `the microphone may reopen when every condition holds`() {
        assertNull(allowed().blockReason())
    }

    @Test
    fun `an unprobed backend does not block the reopen`() {
        assertNull(allowed().copy(backendReachable = null).blockReason())
    }

    @Test
    fun `hands-free off blocks`() {
        assertEquals("hands-free is off", allowed().copy(enabled = false).blockReason())
    }

    @Test
    fun `a backgrounded screen blocks`() {
        assertEquals(
            "the conversation screen is not resumed",
            allowed().copy(screenResumed = false).blockReason(),
        )
    }

    @Test
    fun `a typed reply blocks`() {
        assertEquals(
            "the reply did not follow a voice turn",
            allowed().copy(replyFromVoice = false).blockReason(),
        )
    }

    @Test
    fun `dictation blocks`() {
        assertEquals("dictation is active", allowed().copy(dictating = true).blockReason())
    }

    @Test
    fun `text mode blocks`() {
        assertEquals("text mode is active", allowed().copy(textMode = true).blockReason())
    }

    @Test
    fun `readback turned off mid-reply blocks`() {
        assertEquals("readback is off", allowed().copy(readbackEnabled = false).blockReason())
    }

    @Test
    fun `an error blocks`() {
        assertEquals("the session is in an error state", allowed().copy(error = true).blockReason())
    }

    @Test
    fun `a busy session blocks`() {
        assertEquals("the session is busy", allowed().copy(busy = true).blockReason())
    }

    @Test
    fun `an unreachable backend blocks`() {
        assertEquals(
            "the backend is unreachable",
            allowed().copy(backendReachable = false).blockReason(),
        )
    }

    @Test
    fun `playback that has not drained blocks`() {
        assertEquals(
            "the reply is still playing",
            allowed().copy(playbackComplete = false).blockReason(),
        )
    }

    @Test
    fun `the first failing condition is the reported one`() {
        val blocked = allowed().copy(enabled = false, busy = true, playbackComplete = false)
        assertEquals("hands-free is off", blocked.blockReason())
        assertTrue(blocked.copy(enabled = true).blockReason() == "the session is busy")
    }
}
