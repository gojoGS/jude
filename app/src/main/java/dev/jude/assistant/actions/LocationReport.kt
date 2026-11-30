package dev.jude.assistant.actions

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure location wording and ranking for `phone_location`. Kept free of Android types so the rules
 * that decide what the agent reads (rounding, fix age, provider order) are unit-testable.
 */
object LocationReport {

    /** A last-known fix older than this is replaced by one fresh request when possible. */
    const val STALE_AFTER_MS: Long = 3 * 60_000L

    /** Total budget for one fresh fix; the request is cancelled when it elapses. */
    const val FRESH_FIX_TIMEOUT_MS: Long = 9_000L

    private val HIGH_ACCURACY_ORDER = listOf("gps", "network", "fused", "passive")
    private val BALANCED_ORDER = listOf("network", "fused", "gps", "passive")

    /** One `Location` reduced to the values the report needs. */
    data class Candidate(
        val latitude: Double,
        val longitude: Double,
        val accuracyMetres: Float,
        val timeMs: Long,
        val provider: String,
    )

    /** The chosen fix, with its age already resolved against the current time. */
    data class Fix(
        val latitude: Double,
        val longitude: Double,
        val accuracyMetres: Float,
        val provider: String,
        val ageMs: Long,
        val address: String? = null,
    )

    /**
     * Enabled providers in the order worth asking for them. A precise request starts with GPS; the
     * default prefers the cheaper network provider. Unknown providers stay last.
     */
    fun orderedProviders(available: Collection<String>, highAccuracy: Boolean): List<String> {
        val order = if (highAccuracy) HIGH_ACCURACY_ORDER else BALANCED_ORDER
        return available
            .map { it.lowercase(Locale.US) }
            .distinct()
            .sortedWith(compareBy({ priority(it, order) }, { it }))
    }

    /** Freshest last-known fix wins; provider order only breaks equal timestamps. */
    fun chooseLastKnown(candidates: List<Candidate>, highAccuracy: Boolean): Candidate? =
        candidates
            .sortedWith(
                compareByDescending<Candidate> { it.timeMs }
                    .thenBy {
                        priority(
                            it.provider.lowercase(Locale.US),
                            if (highAccuracy) HIGH_ACCURACY_ORDER else BALANCED_ORDER,
                        )
                    },
            )
            .firstOrNull()

    fun fixAgeMs(timeMs: Long, nowMs: Long): Long = (nowMs - timeMs).coerceAtLeast(0L)

    fun needsFreshFix(ageMs: Long): Boolean = ageMs > STALE_AFTER_MS

    fun isFresh(ageMs: Long): Boolean = !needsFreshFix(ageMs)

    /** Latitude or longitude with about one-metre precision, always using a dot decimal mark. */
    fun formatCoordinate(value: Double): String {
        val normalized = if (abs(value) < 0.000005) 0.0 else value
        return String.format(Locale.US, "%.5f", normalized)
    }

    /** The same rounding as [formatCoordinate], as a number for structured output. */
    fun roundedCoordinate(value: Double): Double = formatCoordinate(value).toDouble()

    fun coordinates(latitude: Double, longitude: Double): String =
        "${formatCoordinate(latitude)}, ${formatCoordinate(longitude)}"

    fun accuracyWording(metres: Float): String = when {
        metres.isNaN() || metres <= 0f -> "accuracy unknown"
        metres < 1f -> "accurate to within 1 m"
        else -> "accurate to about ${metres.roundToInt()} m"
    }

    fun ageWording(ageMs: Long): String {
        if (ageMs < 10_000L) return "just now"
        if (ageMs < 60_000L) return "${(ageMs / 1_000L).coerceAtLeast(1)} seconds ago"
        if (ageMs < 120_000L) return "about a minute ago"
        val minutes = ageMs / 60_000L
        if (minutes < 60L) return "$minutes ${if (minutes == 1L) "minute" else "minutes"} ago"
        val hours = ageMs / 3_600_000L
        if (hours < 24L) {
            return if (hours == 1L) "about an hour ago" else "$hours hours ago"
        }
        val days = ageMs / 86_400_000L
        return "$days ${if (days == 1L) "day" else "days"} ago"
    }

    fun providerLabel(provider: String): String = when (provider.lowercase(Locale.US)) {
        "gps" -> "GPS"
        "network" -> "network"
        "fused" -> "fused"
        "passive" -> "passive"
        else -> provider.ifBlank { "unknown provider" }
    }

    /**
     * Short human-readable answer. Coordinates are always present; a missing address is stated
     * plainly instead of being guessed or omitted.
     */
    fun describe(fix: Fix): String {
        val where = if (fix.address.isNullOrBlank()) {
            "You are at ${coordinates(fix.latitude, fix.longitude)}; the street address is unavailable."
        } else {
            "You are at ${fix.address.trim()} (${coordinates(fix.latitude, fix.longitude)})."
        }
        val accuracy = accuracyWording(fix.accuracyMetres).replaceFirstChar { it.uppercase() }
        val provider = providerLabel(fix.provider)
        return "$where $accuracy, $provider fix from ${ageWording(fix.ageMs)}."
    }

    private fun priority(provider: String, order: List<String>): Int =
        order.indexOf(provider).let { if (it < 0) order.size else it }
}
