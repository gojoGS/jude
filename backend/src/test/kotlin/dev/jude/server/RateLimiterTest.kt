package dev.jude.server

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RateLimiterTest {
    @Test
    fun `allows up to the limit then refuses`() {
        val limiter = RateLimiter(limit = 2, windowMs = 1_000)
        assertTrue(limiter.tryAcquire(now = 0))
        assertTrue(limiter.tryAcquire(now = 100))
        assertFalse(limiter.tryAcquire(now = 200))
    }

    @Test
    fun `window slides`() {
        val limiter = RateLimiter(limit = 1, windowMs = 1_000)
        assertTrue(limiter.tryAcquire(now = 0))
        assertFalse(limiter.tryAcquire(now = 500))
        assertTrue(limiter.tryAcquire(now = 1_000))
    }

    @Test
    fun `retry-after points at the oldest hit`() {
        val limiter = RateLimiter(limit = 1, windowMs = 1_000)
        assertTrue(limiter.tryAcquire(now = 0))
        assertEquals(1, limiter.retryAfterSeconds(now = 500))
        assertEquals(0, limiter.retryAfterSeconds(now = 1_500))
    }
}
