package dev.jude.contracts

/**
 * Feedback catalog exposed as `feedback_<name>`. Filing always asks the user on the phone first; there
 * is no argument that skips the sheet, so a model cannot file anything on its own.
 */
object FeedbackTools {
    val all: List<ToolDefinition> = listOf(
        ToolDefinition(
            name = "file_issue",
            description =
                "File a structured bug report, feature request, or general feedback as a GitHub issue on " +
                    "the Jude repository. Always shows an Allow / Cancel sheet on the phone first and files " +
                    "nothing unless the user allows it. Gather the required details before calling; ask one " +
                    "short follow-up if the user omitted something, and never invent steps, versions, or " +
                    "behavior. For bugs provide steps, expected, actual, frequency, and severity. For features " +
                    "provide the problem, proposal, use case, and importance. Keep the summary focused on the " +
                    "behavior; put settings, environment, and workarounds in context. Do not put secrets, API " +
                    "keys, tokens, phone numbers, addresses, full email contents, or other private data in any " +
                    "field. Device, Android version, Jude version, locale, and conversation id are added " +
                    "automatically. The result is final: do not retry after a decline.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "kind" to Schemas.str(
                        enum = listOf("bug", "feature", "feedback"),
                        description = "bug for something broken, feature for a requested capability, feedback otherwise.",
                    ),
                    "title" to Schemas.str(
                        minLength = 5,
                        maxLength = 120,
                        description = "Specific issue title, e.g. \"Timer stops when the screen turns off\".",
                    ),
                    "summary" to Schemas.str(
                        minLength = 10,
                        maxLength = 2000,
                        description =
                            "Clear description of what happened or what the feedback is about. Include concrete " +
                                "details, not only \"it broke\". For features use this for the problem or need.",
                    ),
                    "area" to Schemas.str(
                        minLength = 2,
                        maxLength = 60,
                        description = "Affected area, e.g. voice input, timers, notifications, Spotify, settings.",
                    ),
                    "steps" to Schemas.str(
                        minLength = 10,
                        maxLength = 3000,
                        description = "Numbered steps that reproduce the bug. Required for kind=bug.",
                    ),
                    "expected" to Schemas.str(
                        minLength = 5,
                        maxLength = 1000,
                        description = "What should have happened. Required for kind=bug.",
                    ),
                    "actual" to Schemas.str(
                        minLength = 5,
                        maxLength = 1000,
                        description = "What actually happened, including errors. Required for kind=bug.",
                    ),
                    "frequency" to Schemas.str(
                        enum = listOf("always", "often", "sometimes", "once"),
                        description = "How often the bug occurs. Required for kind=bug.",
                    ),
                    "severity" to Schemas.str(
                        enum = listOf("low", "medium", "high", "blocker"),
                        description = "Impact of the bug. Required for kind=bug.",
                    ),
                    "proposal" to Schemas.str(
                        minLength = 10,
                        maxLength = 3000,
                        description = "Desired behavior or change. Required for kind=feature.",
                    ),
                    "useCase" to Schemas.str(
                        minLength = 10,
                        maxLength = 2000,
                        description = "Concrete situation where the feature helps. Required for kind=feature.",
                    ),
                    "alternatives" to Schemas.str(
                        maxLength = 2000,
                        description = "Optional alternatives or workarounds already considered.",
                    ),
                    "importance" to Schemas.str(
                        enum = listOf("nice-to-have", "important", "critical"),
                        description = "How important the feature is. Required for kind=feature.",
                    ),
                    "context" to Schemas.str(
                        maxLength = 2000,
                        description =
                            "Optional extra context: settings, recent actions, error text, or special conditions. " +
                                "Never include secrets or private data.",
                    ),
                ),
                required = listOf("kind", "title", "summary", "area"),
            ),
        ),
    )

    const val instructions: String =
        "This tool files bug reports and feature requests as GitHub issues on the Jude repository. " +
            "The user must allow each issue on the phone; file nothing after a decline. Only claim an " +
            "issue was filed when ok is true, and use the returned issue URL or number."
}
