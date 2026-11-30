package dev.jude.contracts

/**
 * The user's own persistent notes and lists. Mounted on the existing phone MCP server, so it adds no
 * server or port. These are not timers or alarms: nothing here fires or notifies, and the phone's
 * reminder tools stay separate.
 */
object NotesTools {
    const val MAX_TITLE_LENGTH = 120
    const val MAX_BODY_LENGTH = 4000
    const val MAX_LIST_NAME_LENGTH = 60
    const val MAX_ITEM_LENGTH = 200
    const val MAX_ITEMS_PER_LIST = 200
    const val MAX_NOTES = 500

    const val MAX_QUERY_LENGTH = 200
    const val MAX_SEARCH_LIMIT = 100
    const val DEFAULT_SEARCH_LIMIT = 20

    val all: List<ToolDefinition> = listOf(
        ToolDefinition(
            name = "note_save",
            description =
                "Save the user's own persistent note. Saving the same title again replaces its body. " +
                    "These are notes, not reminders or alarms; timers and alarms are separate phone tools.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "title" to Schemas.str(
                        minLength = 1,
                        maxLength = MAX_TITLE_LENGTH,
                        description = "Short note title, e.g. \"wifi code\".",
                    ),
                    "body" to Schemas.str(
                        minLength = 1,
                        maxLength = MAX_BODY_LENGTH,
                        description = "The note text.",
                    ),
                ),
                required = listOf("title", "body"),
            ),
        ),
        ToolDefinition(
            name = "note_search",
            description =
                "Search the user's own persistent notes by title or text, newest first. Omit the query " +
                    "to list every note. These are notes, not reminders or alarms; timers and alarms are " +
                    "separate phone tools.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "query" to Schemas.str(
                        minLength = 1,
                        maxLength = MAX_QUERY_LENGTH,
                        description = "Text to find, ignoring case.",
                    ),
                    "limit" to Schemas.int(
                        minimum = 1,
                        maximum = MAX_SEARCH_LIMIT.toLong(),
                        description = "Maximum notes to return (default $DEFAULT_SEARCH_LIMIT).",
                    ),
                ),
            ),
        ),
        ToolDefinition(
            name = "note_delete",
            description =
                "Delete one of the user's own persistent notes by its title. An unknown title is " +
                    "rejected; search first if unsure. These are notes, not reminders or alarms.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "title" to Schemas.str(
                        minLength = 1,
                        maxLength = MAX_TITLE_LENGTH,
                        description = "Exact note title.",
                    ),
                ),
                required = listOf("title"),
            ),
        ),
        ToolDefinition(
            name = "list_add",
            description =
                "Add an item to one of the user's own persistent lists, such as a shopping list. A " +
                    "duplicate item is reported instead of added twice. These are lists, not reminders " +
                    "or alarms; timers and alarms are separate phone tools.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "list" to Schemas.str(
                        minLength = 1,
                        maxLength = MAX_LIST_NAME_LENGTH,
                        description = "List name, e.g. \"shopping list\".",
                    ),
                    "item" to Schemas.str(
                        minLength = 1,
                        maxLength = MAX_ITEM_LENGTH,
                        description = "Item to add.",
                    ),
                ),
                required = listOf("list", "item"),
            ),
        ),
        ToolDefinition(
            name = "list_show",
            description =
                "Show the items on one of the user's own persistent lists with their done state and " +
                    "count. Call it whenever the user asks what is on a list. These are lists, not " +
                    "reminders or alarms.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "list" to Schemas.str(
                        minLength = 1,
                        maxLength = MAX_LIST_NAME_LENGTH,
                        description = "List name.",
                    ),
                ),
                required = listOf("list"),
            ),
        ),
        ToolDefinition(
            name = "list_done",
            description =
                "Cross off one item on the user's own persistent list. If several items match it " +
                    "returns the candidates instead of guessing. These are lists, not reminders or alarms.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "list" to Schemas.str(
                        minLength = 1,
                        maxLength = MAX_LIST_NAME_LENGTH,
                        description = "List name.",
                    ),
                    "item" to Schemas.str(
                        minLength = 1,
                        maxLength = MAX_ITEM_LENGTH,
                        description = "Item to cross off; an exact name or a unique part of it.",
                    ),
                ),
                required = listOf("list", "item"),
            ),
        ),
        ToolDefinition(
            name = "list_remove",
            description =
                "Remove one item from the user's own persistent list. If several items match it " +
                    "returns the candidates instead of guessing. These are lists, not reminders or alarms.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "list" to Schemas.str(
                        minLength = 1,
                        maxLength = MAX_LIST_NAME_LENGTH,
                        description = "List name.",
                    ),
                    "item" to Schemas.str(
                        minLength = 1,
                        maxLength = MAX_ITEM_LENGTH,
                        description = "Item to remove; an exact name or a unique part of it.",
                    ),
                ),
                required = listOf("list", "item"),
            ),
        ),
        ToolDefinition(
            name = "list_clear",
            description =
                "Remove items from the user's own persistent list: all of them, or only the ones " +
                    "already crossed off. Reports how many were removed. These are lists, not reminders " +
                    "or alarms.",
            inputSchema = Schemas.obj(
                properties = mapOf(
                    "list" to Schemas.str(
                        minLength = 1,
                        maxLength = MAX_LIST_NAME_LENGTH,
                        description = "List name.",
                    ),
                    "only_done" to Schemas.bool(
                        description = "Remove only crossed-off items (default false, removes every item).",
                    ),
                ),
                required = listOf("list"),
            ),
        ),
        ToolDefinition(
            name = "list_lists",
            description =
                "List the user's own persistent list names with how many items are still undone. These " +
                    "are lists, not reminders or alarms; timers and alarms are separate phone tools.",
            inputSchema = Schemas.obj(properties = emptyMap()),
        ),
    )

    const val instructions: String =
        "These tools keep the user's own persistent notes and lists across conversations and app " +
            "restarts. They are not timers, reminders, or alarms; use the phone reminder tools for those. " +
            "Call list_show when the user asks what is on a list."
}
