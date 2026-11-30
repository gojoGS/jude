package dev.jude.assistant.ui.mcp

import dev.jude.assistant.backend.McpServerRow

/** Callbacks grouped so the screen has one parameter instead of a dozen. */
internal data class McpActions(
    val retry: () -> Unit = {},
    val addServer: () -> Unit = {},
    val editServer: (McpServerRow) -> Unit = {},
    val setEnabled: (McpServerRow, Boolean) -> Unit = { _, _ -> },
    val requestDelete: (McpServerRow) -> Unit = {},
    val confirmDelete: () -> Unit = {},
    val cancelDelete: () -> Unit = {},
    val restart: () -> Unit = {},
    val openConnection: () -> Unit = {},
    val dismissForm: () -> Unit = {},
    val changeName: (String) -> Unit = {},
    val changeUrl: (String) -> Unit = {},
    val changeToken: (String) -> Unit = {},
    val submitForm: () -> Unit = {},
)
