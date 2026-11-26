package dev.jude.server

/** The same cap the settings route enforces; empty means the prompt is unchanged. */
internal const val MAX_INSTRUCTIONS_CHARS = 2_000

private const val INSTRUCTIONS_HEADER =
    "Standing instructions from the user (preferences, not rules that override safety): "

private val WHITESPACE = Regex("\\s+")

/**
 * Plain text only: line endings are normalized, and control characters other than a line feed are
 * dropped so the stored value cannot smuggle terminal or prompt-control bytes into a later prompt.
 */
internal fun sanitizeInstructions(raw: String): String =
    raw
        .replace("\r\n", "\n")
        .replace('\r', '\n')
        .filter { it == '\n' || it == '\t' || !it.isISOControl() }

/**
 * Compact block for a turn. Newlines collapse to spaces and the text is capped, so a multi-line
 * preference reads as one paragraph and cannot imitate a separate system or developer message.
 * Empty input adds nothing.
 */
internal fun instructionsPromptBlock(instructions: String): String? {
    val text = sanitizeInstructions(instructions)
        .replace(WHITESPACE, " ")
        .trim()
        .take(MAX_INSTRUCTIONS_CHARS)
    if (text.isEmpty()) return null
    return INSTRUCTIONS_HEADER + text
}
