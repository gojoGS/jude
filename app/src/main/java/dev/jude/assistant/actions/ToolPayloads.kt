package dev.jude.assistant.actions

import dev.jude.contracts.ToolArgs
import dev.jude.contracts.ToolResult
import dev.jude.contracts.ToolWire
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Bridge between the device channel's JSON values and the shared tool contract.
 *
 * Shapes and wire keys live in `dev.jude.contracts`; this object only converts, so the phone cannot
 * drift from the schema the backend advertises. The channel already speaks kotlinx types, so no
 * `org.json` value is created on the way in or out.
 */
internal object ToolPayloads {

    fun args(tool: String, args: JsonElement): ToolArgs? =
        runCatching { ToolWire.decodeArgs(tool, args) }.getOrNull()

    fun result(tool: String, data: JsonElement?): ToolResult? {
        if (data == null) return null
        return runCatching { ToolWire.decodeResult(tool, data) }.getOrNull()
    }

    fun encodeArgs(args: ToolArgs): JsonObject = ToolWire.encodeArgs(args)

    fun encodeResult(result: ToolResult): JsonObject = ToolWire.encodeResult(result)
}
