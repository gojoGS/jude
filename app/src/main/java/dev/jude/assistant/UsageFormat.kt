package dev.jude.assistant

import java.util.Locale

/** Usage reported by the backend for one assistant turn. Zero cost means the provider said so. */
data class TurnUsage(
    val costUsd: Double = 0.0,
    val inputTokens: Long = 0,
    val outputTokens: Long = 0,
    val cachedInputTokens: Long = 0,
) {
    fun isEmpty(): Boolean =
        costUsd <= 0.0 && inputTokens <= 0 && outputTokens <= 0 && cachedInputTokens <= 0
}

/**
 * Small, fixed-width-ish labels for the transcript and conversation list. Kept free of Android
 * types so the exact strings are unit tested on the JVM.
 */
object UsageFormat {

    /** "950", "12.4k", "1.2M". */
    fun compactTokens(tokens: Long): String {
        val value = tokens.coerceAtLeast(0)
        return when {
            value < 1_000 -> value.toString()
            value < 999_950 -> decimal(value / 1_000.0, "k")
            else -> decimal(value / 1_000_000.0, "M")
        }
    }

    /**
     * Dollar amount with enough precision to stay useful for sub-cent turns. Null when the
     * provider reported no cost, so a zero is never shown as if it were a real price.
     */
    fun cost(costUsd: Double): String? {
        if (!costUsd.isFinite() || costUsd <= 0.0) return null
        val decimals = when {
            costUsd >= 1.0 -> 2
            costUsd >= 0.01 -> 3
            costUsd >= 0.0001 -> 4
            else -> 6
        }
        var text = String.format(Locale.US, "%.${decimals}f", costUsd)
        val dot = text.indexOf('.')
        if (dot >= 0) {
            while (text.length - dot - 1 > 2 && text.endsWith('0')) {
                text = text.dropLast(1)
            }
        }
        if (text.toDoubleOrNull() == 0.0) return "<\$0.0001"
        return "\$$text"
    }

    /** "12k in · 340 out · $0.0031", omitting parts the provider did not report. */
    fun replyLine(usage: TurnUsage?): String? {
        if (usage == null || usage.isEmpty()) return null
        val promptTokens = (usage.inputTokens + usage.cachedInputTokens).coerceAtLeast(0)
        val parts = buildList {
            if (promptTokens > 0) add("${compactTokens(promptTokens)} in")
            if (usage.outputTokens > 0) add("${compactTokens(usage.outputTokens)} out")
            cost(usage.costUsd)?.let(::add)
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    /** Conversation-list suffix: cost when it is known, otherwise a token total. */
    fun conversationTotal(costUsd: Double, inputTokens: Long, outputTokens: Long): String? {
        cost(costUsd)?.let { return it }
        val tokens = (inputTokens + outputTokens).coerceAtLeast(0)
        return if (tokens > 0) "${compactTokens(tokens)} tokens" else null
    }

    private fun decimal(value: Double, suffix: String): String {
        var text = String.format(Locale.US, "%.1f", value)
        if (text.endsWith(".0")) text = text.dropLast(2)
        return text + suffix
    }
}
