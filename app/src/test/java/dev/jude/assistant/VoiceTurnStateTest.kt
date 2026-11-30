package dev.jude.assistant

import dev.jude.assistant.voice.VoiceTurnState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceTurnStateTest {

    @Test
    fun `begin turn starts listening and mints a new generation`() {
        val state = VoiceTurnState()
        val first = state.beginTurn()
        assertEquals(1, first)
        assertTrue(state.listening)
        assertFalse(state.speechStarted)
        assertEquals(first, state.voiceTurn)
    }

    @Test
    fun `speech is detected only once per turn`() {
        val state = VoiceTurnState()
        state.beginTurn()
        assertTrue(state.markSpeechDetected())
        assertFalse(state.markSpeechDetected())
        assertTrue(state.speechStarted)
    }

    @Test
    fun `turn key is current until capture is cancelled`() {
        val state = VoiceTurnState()
        val turn = state.beginTurn()
        state.markSpeechDetected()
        assertTrue(state.isTurnCurrent(turn))

        state.cancelTurn()
        assertFalse(state.isTurnCurrent(turn))
        assertFalse(state.listening)
        assertEquals(turn + 1, state.voiceTurn)
    }

    @Test
    fun `stale key from an earlier turn is rejected`() {
        val state = VoiceTurnState()
        val first = state.beginTurn()
        state.markSpeechDetected()
        state.finishCapture()

        val second = state.beginTurn()
        state.markSpeechDetected()
        assertFalse(state.isTurnCurrent(first))
        assertTrue(state.isTurnCurrent(second))
    }

    @Test
    fun `snapshot is not usable before speech started`() {
        val state = VoiceTurnState()
        val turn = state.beginTurn()
        assertFalse(state.isTurnCurrent(turn))
    }

    @Test
    fun `finish capture reports speech and invalidates a pending key fetch`() {
        val state = VoiceTurnState()
        val turn = state.beginTurn()
        state.markSpeechDetected()

        assertTrue(state.finishCapture())
        assertFalse(state.listening)
        assertFalse(state.speechStarted)
        assertFalse(state.isTurnCurrent(turn))
        assertEquals(turn + 1, state.voiceTurn)
    }

    @Test
    fun `finish capture without speech reports silence`() {
        val state = VoiceTurnState()
        state.beginTurn()
        assertFalse(state.finishCapture())
    }

    @Test
    fun `pause and resume keep the same session and generation`() {
        val state = VoiceTurnState()
        val turn = state.beginTurn()
        state.markSpeechDetected()

        assertTrue(state.pause())
        assertFalse(state.pause())
        assertTrue(state.paused)
        assertTrue(state.isTurnCurrent(turn))

        assertTrue(state.resume())
        assertFalse(state.paused)
        assertTrue(state.isTurnCurrent(turn))
    }

    @Test
    fun `a failed key fetch ends the turn without reusing its generation`() {
        val state = VoiceTurnState()
        val turn = state.beginTurn()
        state.markSpeechDetected()
        state.failTurn()

        assertFalse(state.listening)
        assertFalse(state.speechStarted)
        assertFalse(state.isTurnCurrent(turn))
    }

    @Test
    fun `abandon capture keeps the generation for the screen that owns the socket`() {
        val state = VoiceTurnState()
        val turn = state.beginTurn()
        state.markSpeechDetected()
        state.abandonCapture()

        assertFalse(state.listening)
        assertEquals(turn, state.voiceTurn)
    }

    @Test
    fun `dictation key is only accepted by the live generation`() {
        val state = VoiceTurnState()
        val generation = state.beginDictation("hello")
        assertTrue(state.isDictationCurrent(generation))
        assertTrue(state.acceptDictationKey(generation))
        assertTrue(state.dictationEngineStarted)
    }

    @Test
    fun `cancelling dictation invalidates a late key`() {
        val state = VoiceTurnState()
        val generation = state.beginDictation("")
        assertTrue(state.cancelDictation())

        assertFalse(state.dictating)
        assertFalse(state.isDictationCurrent(generation))
        assertFalse(state.acceptDictationKey(generation))
        assertEquals(generation + 1, state.dictationGeneration)
    }

    @Test
    fun `finishing dictation clears the mode and bumps its generation`() {
        val state = VoiceTurnState()
        val generation = state.beginDictation("typed")
        state.acceptDictationKey(generation)
        assertTrue(state.beginDictationFinish())
        assertFalse(state.beginDictationFinish())

        assertTrue(state.finishDictation())
        assertFalse(state.dictating)
        assertFalse(state.dictationFinalizing)
        assertFalse(state.dictationEngineStarted)
        assertEquals(generation + 1, state.dictationGeneration)
        assertFalse(state.finishDictation())
    }

    @Test
    fun `dictation merges after text typed before the mic opened`() {
        val state = VoiceTurnState()
        state.beginDictation("hello")
        assertEquals("hello world", state.mergeDictation("world"))
        assertEquals("hello", state.mergeDictation("   "))
    }

    @Test
    fun `dictation appends without a space when the base ends with whitespace`() {
        val state = VoiceTurnState()
        state.beginDictation("hello ")
        assertEquals("hello world", state.mergeDictation("world"))
    }

    @Test
    fun `dictation with an empty base is just the segment`() {
        val state = VoiceTurnState()
        state.beginDictation("")
        assertEquals("world", state.mergeDictation("world"))
    }
}
