package dev.jude.assistant.session

import dev.jude.assistant.voice.HandsFreeConditions
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The hands-free reopen timer: it reopens once, and only while its generation is current. */
class HandsFreeVoiceTest {

    private val logs = mutableListOf<String>()
    private val log = object : SessionLog {
        override fun add(message: String) {
            logs += message
        }

        override fun addAction(tool: String, ok: Boolean, summary: String) = Unit
    }

    private fun allowed(): HandsFreeConditions = HandsFreeConditions(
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

    private fun TestScope.handsFree(
        conditions: () -> HandsFreeConditions = { allowed() },
        onStart: () -> Unit = {},
    ): HandsFreeVoice = HandsFreeVoice(
        scope = this,
        log = log,
        conditions = { conditions() },
        startTurn = onStart,
    )

    @Test
    fun `a spoken reply reopens the microphone after the settle delay`() = runTest {
        var starts = 0
        val handsFree = handsFree(onStart = { starts++ })
        handsFree.noteVoiceTurn()

        handsFree.onReplySpoken()
        runCurrent()
        assertEquals(0, starts)

        advanceTimeBy(HandsFreeVoice.REOPEN_DELAY_MS + 1)
        runCurrent()

        assertEquals(1, starts)
        assertTrue(logs.any { it.contains("mic reopened") })
    }

    @Test
    fun `an invalidation before the timer fires keeps the microphone closed`() = runTest {
        var starts = 0
        val handsFree = handsFree(onStart = { starts++ })

        handsFree.onReplySpoken()
        handsFree.invalidate()
        advanceTimeBy(HandsFreeVoice.REOPEN_DELAY_MS + 1)
        runCurrent()

        assertEquals(0, starts)
        assertTrue(logs.any { it.contains("user moved on") })
    }

    @Test
    fun `a typed turn keeps the microphone closed`() = runTest {
        var starts = 0
        val handsFree = handsFree(onStart = { starts++ })
        handsFree.noteVoiceTurn()

        handsFree.onReplySpoken()
        handsFree.noteTypedTurn()
        advanceTimeBy(HandsFreeVoice.REOPEN_DELAY_MS + 1)
        runCurrent()

        assertEquals(0, starts)
    }

    @Test
    fun `conditions are read when the timer fires, not when it is scheduled`() = runTest {
        var starts = 0
        var current = allowed()
        val handsFree = handsFree(conditions = { current }, onStart = { starts++ })
        handsFree.noteVoiceTurn()

        handsFree.onReplySpoken()
        current = allowed().copy(screenResumed = false)
        advanceTimeBy(HandsFreeVoice.REOPEN_DELAY_MS + 1)
        runCurrent()

        assertEquals(0, starts)
        assertTrue(logs.any { it.contains("screen is not resumed") })
    }
}
