package dev.jude.assistant.conversation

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
