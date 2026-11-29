package dev.jude.assistant

import dev.jude.contracts.JudeJson
import dev.jude.contracts.ToolArgs
import dev.jude.contracts.ToolResult
import dev.jude.contracts.ToolWire
import org.json.JSONObject

/**
 * Bridge between the device channel's [JSONObject] payloads and the shared tool contract.
 *
 * Shapes and wire keys live in `dev.jude.contracts`; this object only converts, so the phone cannot
 * drift from the schema the backend advertises.
 */
internal object ToolPayloads {

    fun args(tool: String, args: JSONObject): ToolArgs? = runCatching {
        ToolWire.decodeArgs(tool, JudeJson.parseToJsonElement(args.toString()))
    }.getOrNull()

    fun result(tool: String, data: JSONObject?): ToolResult? {
        if (data == null) return null
        return runCatching {
            ToolWire.decodeResult(tool, JudeJson.parseToJsonElement(data.toString()))
        }.getOrNull()
    }

    fun encodeArgs(args: ToolArgs): JSONObject =
        JSONObject(ToolWire.encodeArgs(args).toString())

    fun encodeResult(result: ToolResult): JSONObject =
        JSONObject(ToolWire.encodeResult(result).toString())
}
