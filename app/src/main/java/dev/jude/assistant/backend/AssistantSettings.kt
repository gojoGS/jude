package dev.jude.assistant.backend

import org.json.JSONArray
import org.json.JSONObject

/** Model identifiers match what the backend and OpenCode use. */
data class ModelSelection(
    val providerID: String,
    val id: String,
    val variant: String? = null,
)

data class ModelOption(
    val providerID: String,
    val id: String,
    val name: String,
)

/** The model, step-limit, and instruction state shown by the assistant settings screen. */
data class AssistantSettings(
    val model: ModelSelection?,
    val effectiveModel: ModelSelection?,
    val steps: Int?,
    val instructions: String = "",
    val models: List<ModelOption>,
)

/** Wire parsing for the assistant settings endpoints. */
internal object AssistantSettingsJson {

    fun parse(raw: String): AssistantSettings {
        val root = JSONObject(raw)
        val models = buildList {
            val array = root.optJSONArray("models") ?: JSONArray()
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val providerID = item.optString("providerID")
                val id = item.optString("id")
                if (providerID.isNotBlank() && id.isNotBlank()) {
                    add(
                        ModelOption(
                            providerID = providerID,
                            id = id,
                            name = item.optString("name").ifBlank { id },
                        ),
                    )
                }
            }
        }
        return AssistantSettings(
            model = selection(root.optJSONObject("model")),
            effectiveModel = selection(root.optJSONObject("effectiveModel")),
            steps = if (root.has("steps") && !root.isNull("steps")) root.optInt("steps") else null,
            instructions = root.optString("instructions"),
            models = models,
        )
    }

    fun selectionJson(selection: ModelSelection?): Any = if (selection == null) {
        JSONObject.NULL
    } else {
        JSONObject()
            .put("providerID", selection.providerID)
            .put("id", selection.id)
            .apply {
                selection.variant?.takeIf { it.isNotBlank() }?.let { put("variant", it) }
            }
    }

    private fun selection(item: JSONObject?): ModelSelection? {
        if (item == null) return null
        val providerID = item.optString("providerID")
        val id = item.optString("id")
        if (providerID.isBlank() || id.isBlank()) return null
        return ModelSelection(
            providerID = providerID,
            id = id,
            variant = item.optString("variant").takeIf { it.isNotBlank() },
        )
    }
}
