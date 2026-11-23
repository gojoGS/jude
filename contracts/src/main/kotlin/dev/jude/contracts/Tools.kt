package dev.jude.contracts

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Model-facing tool contract. The catalog is shared with the app so the schemas the model sees
 * cannot drift from the actions the phone validates.
 */
@Serializable
data class ToolDefinition(
    val name: String,
    val description: String,
    val inputSchema: JsonObject,
    /** Ask the phone to show its Allow / Cancel sheet before executing. */
    val confirm: Boolean = false,
)

/** Small builders for the JSON Schema subset MCP tools use. */object Schemas {
    fun obj(
        properties: Map<String, JsonObject>,
        required: List<String> = emptyList(),
        additional: Boolean = false,
    ): JsonObject = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            for ((name, schema) in properties) put(name, schema)
        }
        if (required.isNotEmpty()) {
            putJsonArray("required") { required.forEach { add(it) } }
        }
        put("additionalProperties", additional)
    }

    fun str(
        description: String? = null,
        enum: List<String>? = null,
        minLength: Int? = null,
        maxLength: Int? = null,
    ): JsonObject = buildJsonObject {
        put("type", "string")
        if (description != null) put("description", description)
        if (enum != null) putJsonArray("enum") { enum.forEach { add(it) } }
        if (minLength != null) put("minLength", minLength)
        if (maxLength != null) put("maxLength", maxLength)
    }

    fun int(description: String? = null, minimum: Long? = null, maximum: Long? = null): JsonObject =
        buildJsonObject {
            put("type", "integer")
            if (description != null) put("description", description)
            if (minimum != null) put("minimum", minimum)
            if (maximum != null) put("maximum", maximum)
        }

    fun num(description: String? = null, minimum: Double? = null, maximum: Double? = null): JsonObject =
        buildJsonObject {
            put("type", "number")
            if (description != null) put("description", description)
            if (minimum != null) put("minimum", minimum)
            if (maximum != null) put("maximum", maximum)
        }

    fun bool(description: String? = null): JsonObject = buildJsonObject {
        put("type", "boolean")
        if (description != null) put("description", description)
    }

    fun strArray(
        description: String? = null,
        items: JsonObject? = null,
        maxItems: Int? = null,
    ): JsonObject =
        buildJsonObject {
            put("type", "array")
            if (description != null) put("description", description)
            if (maxItems != null) put("maxItems", maxItems)
            if (items != null) putJsonObject("items") { items.forEach { (k, v) -> put(k, v) } }
        }

    fun intArray(description: String? = null, minimum: Long? = null, maximum: Long? = null): JsonObject =
        buildJsonObject {
            put("type", "array")
            if (description != null) put("description", description)
            putJsonObject("items") {
                put("type", "integer")
                if (minimum != null) put("minimum", minimum)
                if (maximum != null) put("maximum", maximum)
            }
        }
}
