package dev.jude.assistant

import dev.jude.assistant.voice.SentenceBuffer
import dev.jude.assistant.voice.SpeechQueueState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechQueueStateTest {

    private fun item(text: String, explicit: Boolean = false) =
        SpeechQueueState.Item(text, "en", explicit)

    @Test
    fun `queue starts speaking in order`() {
        val queue = SpeechQueueState()
        queue.add(item("one"))
        queue.add(item("two"))

        assertEquals("one", queue.removeFirst()?.text)
        assertEquals("two", queue.removeFirst()?.text)
        assertNull(queue.removeFirst())
        assertTrue(queue.isEmpty())
    }

    @Test
    fun `start marks the queue active until playback settles`() {
        val queue = SpeechQueueState()
        queue.add(item("one"))
        queue.removeFirst()
        queue.markActive()

        assertTrue(queue.active)
        queue.markIdle()
        assertFalse(queue.active)
    }

    @Test
    fun `cancel drops queued and prefetched speech`() {
        val queue = SpeechQueueState()
        queue.add(item("one"))
        queue.add(item("two"))
        queue.prefetch("key")
        queue.markActive()

        queue.cancel()

        assertTrue(queue.isEmpty())
        assertNull(queue.prefetchedKey)
        assertFalse(queue.active)
        assertFalse(queue.keyFetching)
    }

    @Test
    fun `a key fetch from before a cancel is stale`() {
        val queue = SpeechQueueState()
        val generation = queue.generation

        queue.cancel()

        assertFalse(queue.isCurrent(generation))
        assertTrue(queue.isCurrent(queue.generation))
    }

    @Test
    fun `prefetched key is handed over once`() {
        val queue = SpeechQueueState()
        queue.prefetch("key")

        assertEquals("key", queue.takePrefetched())
        assertNull(queue.takePrefetched())
    }

    @Test
    fun `readback off drops non-explicit items but keeps developer tests`() {
        val queue = SpeechQueueState()
        queue.add(item("reply"))
        queue.add(item("test", explicit = true))
        queue.add(item("later"))

        queue.dropIneligible(spokenEnabled = false)

        assertEquals(2, queue.size)
        assertEquals("test", queue.removeFirst()?.text)
    }

    @Test
    fun `readback on keeps every item`() {
        val queue = SpeechQueueState()
        queue.add(item("reply"))
        queue.add(item("test", explicit = true))

        queue.dropIneligible(spokenEnabled = true)

        assertEquals(2, queue.size)
    }
}

class SentenceBufferTest {

    @Test
    fun `complete sentences are spoken as they arrive`() {
        val buffer = SentenceBuffer()

        assertEquals(emptyList<String>(), buffer.append("Hello"))
        assertEquals(listOf("Hello world."), buffer.append(" world. Next"))
        assertEquals(listOf("Next one!"), buffer.append(" one!"))
    }

    @Test
    fun `finish flushes the tail without punctuation`() {
        val buffer = SentenceBuffer()
        buffer.append("Hello world")

        assertEquals(listOf("Hello world"), buffer.finish())
        assertEquals(emptyList<String>(), buffer.finish())
    }

    @Test
    fun `a too-short fragment merges with the next sentence`() {
        val buffer = SentenceBuffer()

        assertEquals(emptyList<String>(), buffer.append("... Hi"))
        assertEquals(listOf("... Hi there."), buffer.append(" there."))
    }

    @Test
    fun `newline and ellipsis end a sentence`() {
        val buffer = SentenceBuffer()

        assertEquals(listOf("First", "Second…"), buffer.append("First\nSecond…"))
    }

    @Test
    fun `force flush drops a tail that has no words`() {
        val buffer = SentenceBuffer()
        assertEquals(listOf("Hello."), buffer.append("Hello."))
        assertEquals(emptyList<String>(), buffer.append(" ..."))

        assertEquals(emptyList<String>(), buffer.finish())
    }

    @Test
    fun `clear drops an unfinished tail`() {
        val buffer = SentenceBuffer()
        buffer.append("unfinished thought")
        buffer.clear()

        assertEquals(emptyList<String>(), buffer.finish())
    }
}
