package dev.jude.assistant
import dev.jude.contracts.ToolResult



/** Result of one phone action. `payload` is optional structured detail for the agent. */
data class ActionResult(val ok: Boolean, val message: String, val payload: ToolResult? = null)
