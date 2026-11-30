package dev.jude.server

import dev.jude.contracts.ModelOption
import dev.jude.contracts.ModelSelection
import dev.jude.contracts.UsageStats
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Sums the assistant messages created at or after [sinceMs]. A single agentic turn produces one
 * assistant message per model call, so the turn total is the sum, not the last message. Returns
 * null when the turn produced no assistant message or the provider reported neither cost nor
 * tokens; a reported zero cost with tokens is kept as-is because it is real data.
 */
fun assistantUsage(messages: JsonObject?, sinceMs: Long): UsageStats? {
    val data = messages?.get("data") as? JsonArray ?: return null
    var cost = 0.0
    var input = 0L
    var output = 0L
    var cached = 0L
    var found = false
    // Each malformed field skips the rest of one message while the total keeps accumulating.
    @Suppress("LoopWithTooManyJumpStatements")
    for (element in data) {
        val message = element as? JsonObject ?: continue
        if (message.string("type") != "assistant") continue
        val created = (message["time"] as? JsonObject)?.long("created") ?: continue
        if (created < sinceMs) continue
        found = true
        cost += (message["cost"] as? JsonPrimitive)?.content?.toDoubleOrNull() ?: 0.0
        val tokens = message["tokens"] as? JsonObject ?: continue
        input += tokens.long("input") ?: 0L
        output += tokens.long("output") ?: 0L
        cached += (tokens["cache"] as? JsonObject)?.long("read") ?: 0L
    }
    if (!found) return null
    val usage = UsageStats(cost, input, output, cached)
    return usage.takeUnless { it.isEmpty() }
}

/**
 * Parses `/api/model`. Only enabled chat models are offered; the server also lists image, video
 * and disabled entries which cannot run a Jude turn. Null means the payload was not a model list.
 */
fun modelOptions(response: JsonObject?): List<ModelOption>? {
    val data = response?.get("data") as? JsonArray ?: return null
    return data.mapNotNull { element ->
        val model = element as? JsonObject ?: return@mapNotNull null
        if (model.string("type") != "chat") return@mapNotNull null
        if (model["enabled"]?.let { (it as? JsonPrimitive)?.content == "false" } == true) return@mapNotNull null
        // Jude acts through tools; a model that explicitly cannot call them would break every
        // phone action, so it is not offered. Missing capabilities stay listed.
        val tools = (model["capabilities"] as? JsonObject)
            ?.get("tools")
            ?.let { (it as? JsonPrimitive)?.content }
        if (tools == "false") return@mapNotNull null
        val providerID = model.string("providerID") ?: return@mapNotNull null
        val id = model.string("id") ?: return@mapNotNull null
        val name = model.string("name")?.takeIf { it.isNotBlank() } ?: id
        ModelOption(providerID = providerID, id = id, name = name)
    }
}

/** Finds the configured agent in `/api/agent` and returns its pinned model and step limit. */
fun agentDetails(response: JsonObject?, agentId: String): AgentDetails? {
    val data = response?.get("data") as? JsonArray ?: return null
    val agent = data
        .mapNotNull { it as? JsonObject }
        .firstOrNull { it.string("id") == agentId }
        ?: return null
    return AgentDetails(
        model = modelSelection(agent["model"] as? JsonObject),
        steps = (agent["steps"] as? JsonPrimitive)?.content?.toIntOrNull(),
    )
}

fun modelSelection(json: JsonObject?): ModelSelection? {
    val providerID = json?.string("providerID") ?: return null
    val id = json.string("id") ?: return null
    return ModelSelection(providerID = providerID, id = id, variant = json.string("variant"))
}

private fun JsonObject.string(key: String): String? =
    (this[key] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() }

private fun JsonObject.long(key: String): Long? =
    (this[key] as? JsonPrimitive)?.content?.toLongOrNull()
