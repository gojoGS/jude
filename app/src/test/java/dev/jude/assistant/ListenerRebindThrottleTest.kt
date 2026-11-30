package dev.jude.assistant

import dev.jude.assistant.voice.ListenerRebindThrottle
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ListenerRebindThrottleTest {

    private var now = 1_000_000_000L
    private val throttle = ListenerRebindThrottle(10_000L * 1_000_000L) { now }

    @Test
    fun `first rebind is allowed`() {
        assertTrue(throttle.canRequest())
    }

    @Test
    fun `recent rebind is throttled until the window passes`() {
        throttle.markRequested()
        assertFalse(throttle.canRequest())

        now += 9_999_000_000L
        assertFalse(throttle.canRequest())

        now += 1_000_000L
        assertTrue(throttle.canRequest())
    }

    @Test
    fun `marking a new request restarts the window`() {
        throttle.markRequested()
        now += 10_000_000_000L
        assertTrue(throttle.canRequest())

        throttle.markRequested()
        now += 5_000_000_000L
        assertFalse(throttle.canRequest())
    }
}
