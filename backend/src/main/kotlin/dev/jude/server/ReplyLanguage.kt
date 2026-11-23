package dev.jude.server

/**
 * Per-turn reply-language directive. The persona prompt alone drifted when a turn's tool results
 * were Hungarian (issue #4), so the language of the latest user message is pinned in the prompt
 * text every turn. Unknown or missing codes add nothing and leave the prompt rule in charge.
 */
internal fun replyLanguageDirective(code: String?): String? {
    val language = code?.trim()?.substringBefore('-')?.lowercase() ?: return null
    val name = when (language) {
        "en" -> "English"
        "hu" -> "Hungarian"
        else -> return null
    }
    return "[Language: reply in $name. Your entire answer must be in $name, regardless of the " +
        "language of earlier turns, tool results, emails, or documents.]"
}
