package dev.jude.assistant

import dev.jude.assistant.voice.ListenerConnectDeadline
import org.junit.Assert.assertEquals
import org.junit.Test

class ListenerConnectDeadlineTest {

    private var now = 1_000_000_000L

    @Test
    fun `remaining time shrinks with the clock`() {
        val deadline = ListenerConnectDeadline(2_500L) { now }
        assertEquals(2_500_000_000L, deadline.remainingNanos())
        now += 1_000_000_000L
        assertEquals(1_500_000_000L, deadline.remainingNanos())
    }

    @Test
    fun `spent budget reports zero and never goes negative`() {
        val deadline = ListenerConnectDeadline(500L) { now }
        now += 900_000_000L
        assertEquals(0L, deadline.remainingNanos())
    }

    @Test
    fun `non-positive timeout is already spent`() {
        assertEquals(0L, ListenerConnectDeadline(0L) { now }.remainingNanos())
        assertEquals(0L, ListenerConnectDeadline(-5L) { now }.remainingNanos())
    }
}
