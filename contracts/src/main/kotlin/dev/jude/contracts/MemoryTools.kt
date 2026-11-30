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
        ToolDefinition(
            name = "memory_suggest",
            description =
                "Suggest one durable user fact or preference for the user to accept in the Knowledge " +
                    "tab instead of storing it yourself. Use it when the user shares a lasting fact or " +
                    "preference about themselves without asking you to remember it. The same key " +
                    "replaces the earlier suggestion, and a key that is already stored is refused. " +
                    "Suggest only durable facts and preferences, never passwords, one-time codes, card " +
                    "numbers, API keys, tokens, or other secrets, one-off details, or something the user " +
                    "already has stored.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "key" to Schemas.str(
                        minLength = 1,
                        maxLength = MAX_KEY_LENGTH,
                        description = "Short stable label, e.g. \"sister's birthday\".",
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
    )

    const val instructions: String =
        "These tools keep durable user facts and preferences across conversations. Only remember what " +
            "the user explicitly asks you to remember, and never store passwords, one-time codes, card " +
            "numbers, API keys, tokens, or other secrets. Use memory_suggest for a durable fact or " +
            "preference about the user that they did not ask you to remember: suggest only durable " +
            "facts and preferences, never secrets, credentials, one-off details, or something the user " +
            "already has stored; suggestions are shown in Knowledge for the user to accept, and are " +
            "not memory until they do."
}
