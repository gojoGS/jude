package dev.jude.contracts

/**
 * Cross-conversation memory catalog. It is mounted on the existing phone MCP server, so it adds no
 * server or port. Only durable facts and preferences the user explicitly asks to remember belong
 * here; secrets must never be stored.
 */
object MemoryTools {
    const val MAX_KEY_LENGTH = 80
    const val MAX_VALUE_LENGTH = 500
    const val MAX_ENTRIES = 50

    val all: List<ToolDefinition> = listOf(
        ToolDefinition(
            name = "memory_remember",
            description =
                "Remember one durable user fact or preference across all conversations, such as a " +
                    "timezone, dietary rule, or preferred name. Use it only when the user explicitly asks " +
                    "you to remember something. Storing the same key again replaces its value. At most " +
                    "$MAX_ENTRIES memories are kept. Never store passwords, one-time codes, card numbers, " +
                    "API keys, tokens, or other secrets.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "key" to Schemas.str(
                        minLength = 1,
                        maxLength = MAX_KEY_LENGTH,
                        description = "Short stable label, e.g. \"home city\" or \"coffee order\".",
                    ),
                    "value" to Schemas.str(
                        minLength = 1,
                        maxLength = MAX_VALUE_LENGTH,
                        description = "The fact or preference in one short sentence.",
                    ),
                ),
                required = listOf("key", "value"),
            ),
        ),
        ToolDefinition(
            name = "memory_forget",
            description =
                "Forget one durable fact or preference that the user explicitly asked you to remember, " +
                    "by its key. Use it only when the user explicitly asks you to forget something. An " +
                    "unknown key is rejected; call memory_list to see the stored keys. Never store or " +
                    "repeat passwords, one-time codes, card numbers, API keys, tokens, or other secrets.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "key" to Schemas.str(
                        minLength = 1,
                        maxLength = MAX_KEY_LENGTH,
                        description = "Key from memory_list.",
                    ),
                ),
                required = listOf("key"),
            ),
        ),
        ToolDefinition(
            name = "memory_list",
            description =
                "List every durable fact and preference the user explicitly asked you to remember across " +
                    "conversations, with its key. Use it when the user asks what you remember or before " +
                    "forgetting an entry. Never store or repeat passwords, one-time codes, card numbers, " +
                    "API keys, tokens, or other secrets.",
            inputSchema = Schemas.obj(properties = emptyMap()),
        ),
    )

    val instructions: String =
        "These tools keep durable user facts and preferences across conversations. Only remember what " +
            "the user explicitly asks you to remember, and never store passwords, one-time codes, card " +
            "numbers, API keys, tokens, or other secrets."
}
