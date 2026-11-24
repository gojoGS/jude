package dev.jude.assistant

/** Result of one phone action. `payload` is optional structured detail for the agent. */
data class ActionResult(val ok: Boolean, val message: String, val payload: ToolResult? = null)
