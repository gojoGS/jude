package dev.jude.contracts

import kotlinx.serialization.json.JsonElement

/**
 * Result of executing one tool. This is the single shape both MCP servers and the phone relay use, so
 * "did it work" is never inferred from prose.
 */
data class ToolOutcome(
    val ok: Boolean,
    val message: String = "",
    val data: JsonElement? = null,
) {
    /** Text block the model sees: status line first, then detail, then structured data. */
    fun render(): String = buildString {
        append(if (ok) "ok" else "error")
        if (message.isNotEmpty()) append('\n').append(message)
        if (data != null) append('\n').append(data.toString())
    }

    companion object {
        fun notConnected(): ToolOutcome = ToolOutcome(
            ok = false,
            message = "Phone not connected. Open the Jude app on the phone and keep it in the foreground.",
        )
    }
}
