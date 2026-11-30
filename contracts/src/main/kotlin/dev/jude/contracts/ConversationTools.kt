package dev.jude.contracts

/**
 * Recall across earlier conversations. The backend keeps a lexical index of every transcript it
 * already stores; this tool reads it and returns short snippets, never whole transcripts. It is
 * mounted on the existing phone MCP server, so it adds no server or port.
 */
object ConversationTools {
    const val MAX_QUERY_LENGTH = 200
    const val DEFAULT_LIMIT = 5
    const val MAX_LIMIT = 5
    const val SNIPPET_CHARS = 200

    val all: List<ToolDefinition> = listOf(
        ToolDefinition(
            name = "conversation_search",
            description =
                "Search the user's earlier conversations by message text or conversation title. Use " +
                    "it when the user asks what was said or decided in an earlier conversation, when " +
                    "they ask when they last mentioned something, or when they want a summary across " +
                    "threads. The conversation being asked in is never returned. Returns at most " +
                    "$MAX_LIMIT conversations with a short snippet and the date; it never returns " +
                    "whole transcripts. A blank query is rejected.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "query" to Schemas.str(
                        minLength = 1,
                        maxLength = MAX_QUERY_LENGTH,
                        description = "Words to find in earlier messages or conversation titles.",
                    ),
                    "limit" to Schemas.int(
                        minimum = 1,
                        maximum = MAX_LIMIT.toLong(),
                        description = "Maximum conversations to return (default $DEFAULT_LIMIT).",
                    ),
                    "sinceIso" to Schemas.str(
                        description = "Optional ISO date or timestamp; ignore older conversations.",
                    ),
                ),
                required = listOf("query"),
            ),
        ),
    )

    const val instructions: String =
        "conversation_search reads earlier conversations the user had with you. Use it when the " +
            "user asks what was said or decided in an earlier conversation. Reply from the returned " +
            "snippets and dates; never invent details that are not in them."
}
