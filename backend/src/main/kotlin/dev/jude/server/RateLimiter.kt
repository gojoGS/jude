package dev.jude.server

/**
 * Sliding-window limiter. The backend has exactly one user, so a single bucket per expensive route is
 * enough: it stops a retry storm from burning Soniox keys or model turns.
 */
class RateLimiter(private val limit: Int, private val windowMs: Long = 60_000) {
    private val hits = ArrayDeque<Long>()

    @Synchronized
    fun tryAcquire(now: Long = System.currentTimeMillis()): Boolean {
        while (hits.isNotEmpty() && now - hits.first() >= windowMs) {
            hits.removeFirst()
        }
        if (hits.size >= limit) return false
        hits.addLast(now)
        return true
    }

    @Synchronized
    fun retryAfterSeconds(now: Long = System.currentTimeMillis()): Long {
        val oldest = hits.firstOrNull() ?: return 0
        val remaining = windowMs - (now - oldest)
        return if (remaining <= 0) 0 else (remaining + 999) / 1_000
    }
}

/** Limits for the two routes that cost money or hold a scarce resource. */
class Limits(
    val soniox: RateLimiter = RateLimiter(limit = 30),
    val chat: RateLimiter = RateLimiter(limit = 30),
)
