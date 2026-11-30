package dev.jude.assistant

import dev.jude.assistant.conversation.TranscriptScrollPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TranscriptScrollPolicyTest {

    @Test
    fun `pinned to bottom follows new content`() {
        assertTrue(TranscriptScrollPolicy.shouldFollow(lastVisiblePosition = 9, itemCount = 10))
        assertTrue(TranscriptScrollPolicy.shouldFollow(lastVisiblePosition = 8, itemCount = 10))
    }

    @Test
    fun `scrolled up into history stays put`() {
        assertFalse(TranscriptScrollPolicy.shouldFollow(lastVisiblePosition = 7, itemCount = 10))
        assertFalse(TranscriptScrollPolicy.shouldFollow(lastVisiblePosition = 0, itemCount = 10))
    }

    @Test
    fun `empty transcript and first layout follow`() {
        assertTrue(TranscriptScrollPolicy.shouldFollow(lastVisiblePosition = -1, itemCount = 0))
        assertTrue(TranscriptScrollPolicy.shouldFollow(lastVisiblePosition = -1, itemCount = 3))
    }

    @Test
    fun `tolerance widens the pinned window`() {
        assertFalse(TranscriptScrollPolicy.shouldFollow(lastVisiblePosition = 7, itemCount = 10, tolerance = 1))
        assertTrue(TranscriptScrollPolicy.shouldFollow(lastVisiblePosition = 7, itemCount = 10, tolerance = 2))
    }
}
