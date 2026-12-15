package dev.jude.assistant.backup

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject

/**
 * The phone's half of a backup (`phone.json`).
 *
 * Only an explicit list of preference files and keys travels: the pairing store, the Spotify
 * session, the event log, self-test state, SMS, automation run counters, and the last Wi-Fi SSID
 * never leave the device. Replace restores every listed key; merge keeps what is already stored
 * and only adds missing keys, drafts, list entries, and array items.
 */
object PhoneBackup {

    const val FORMAT_VERSION = 1

    private data class PrefsSpec(
        val name: String,
        val allows: (String) -> Boolean,
    )

    private val SPECS = listOf(
        PrefsSpec("jude_drafts") { it.isNotBlank() },
        PrefsSpec("jude_reminders") { it == "reminders" },
        PrefsSpec("jude_briefings") { it in setOf("briefings", "enabled", "quiet_start", "quiet_end") },
        PrefsSpec("jude_automations") { it == "automations" },
        PrefsSpec("jude_voice") {
            it in setOf("spoken_replies", "auto_send", "vad_gate", "voice", "speed") ||
                it.startsWith("voice_")
        },
        PrefsSpec("jude_notification_rules") { it == "rules" },
        PrefsSpec("jude_appearance") { it in setOf("theme", "theme_mode") },
        PrefsSpec("jude_actions") {
            it in setOf("actions_enabled", "background_enabled", "disabled_tools", "blocked_packages")
        },
        // Opt-in switches and app names only. Captured screen text is never written to prefs.
        PrefsSpec("jude_screen") {
            it in setOf("enabled", "ask_every_time", "blocked_packages")
        },
    )

    private val JSON_ARRAY_KEYS = setOf("reminders", "briefings", "automations")
    private val BOOL_KEYS = setOf(
        "spoken_replies",
        "auto_send",
        "vad_gate",
        "enabled",
        "ask_every_time",
        "actions_enabled",
        "background_enabled",
    )
    private val INT_KEYS = setOf("quiet_start", "quiet_end")
    private val STRING_SET_KEYS = setOf("disabled_tools", "blocked_packages")

    // ------------------------------------------------------------- export

    fun export(context: Context): JSONObject {
        val files = SPECS.associate { spec ->
            spec.name to context.applicationContext
                .getSharedPreferences(spec.name, Context.MODE_PRIVATE)
                .all
        }
        return encode(files)
    }

    /** Pure format step: filters every unknown file and key out before anything is written. */
    fun encode(files: Map<String, Map<String, Any?>>): JSONObject {
        val prefs = JSONObject()
        for (spec in SPECS) {
            val values = files[spec.name]
            if (values != null) {
                val encoded = JSONObject()
                for ((key, value) in values) {
                    if (spec.allows(key)) {
                        jsonValue(value)?.let { encoded.put(key, it) }
                    }
                }
                if (encoded.length() > 0) prefs.put(spec.name, encoded)
            }
        }
        return JSONObject()
            .put("formatVersion", FORMAT_VERSION)
            .put("prefs", prefs)
    }

    // ------------------------------------------------------------ restore

    fun apply(context: Context, phone: JSONObject, merge: Boolean) {
        val prefsJson = phone.optJSONObject("prefs") ?: JSONObject()
        for (spec in SPECS) {
            val prefs = context.applicationContext.getSharedPreferences(spec.name, Context.MODE_PRIVATE)
            val current = prefs.all
            val incoming = prefsJson.optJSONObject(spec.name) ?: JSONObject()
            prefs.edit {
                if (!merge) {
                    for (key in current.keys) {
                        if (spec.allows(key)) remove(key)
                    }
                }
                val keys = incoming.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val restored = if (spec.allows(key)) {
                        restoreValue(key, incoming.opt(key))
                    } else {
                        null
                    }
                    if (restored != null) {
                        val existing = current[key]
                        when {
                            !merge -> writeValue(this, key, restored)
                            existing == null -> writeValue(this, key, restored)
                            else -> mergedValue(key, existing, restored)
                                ?.let { writeValue(this, key, it) }
                        }
                    }
                }
            }
        }
    }

    /**
     * The value a merge should write for an existing key, or null to keep the stored one. Only
     * reminders, briefings, and automations grow by missing id, and only the app blocklists union.
     */
    internal fun mergedValue(key: String, current: Any?, incoming: Any?): Any? = when {
        incoming == null -> null
        key in JSON_ARRAY_KEYS -> {
            val merged = mergeByIds(current as? String, incoming as? String)
            merged?.takeIf { it != current }
        }
        key in STRING_SET_KEYS -> {
            val existing = current.asStringSet()
            val union = existing + incoming.asStringSet()
            union.takeIf { it != existing }
        }
        else -> null
    }

    /** Appends entries whose `id` is not already present. Null when nothing was added. */
    internal fun mergeByIds(currentJson: String?, incomingJson: String?): String? {
        if (incomingJson.isNullOrBlank()) return null
        val current = jsonArray(currentJson)
        val incoming = jsonArray(incomingJson)
        val seen = buildSet {
            for (index in 0 until current.length()) {
                current.optJSONObject(index)?.optLong("id", 0L)?.takeIf { it > 0L }?.let(::add)
            }
        }
        var added = false
        for (index in 0 until incoming.length()) {
            val item = incoming.optJSONObject(index)
            val id = item?.optLong("id", 0L) ?: 0L
            if (item != null && id > 0L && id !in seen) {
                current.put(item)
                added = true
            }
        }
        return if (added) current.toString() else null
    }

    /** Converts one decoded JSON value to the type the preference key expects. */
    internal fun restoreValue(key: String, raw: Any?): Any? = when {
        raw == null || raw === JSONObject.NULL -> null
        key == "speed" -> (raw as? Number)?.toFloat()
        key in INT_KEYS -> (raw as? Number)?.toInt()
        key in BOOL_KEYS -> raw as? Boolean
        key in STRING_SET_KEYS -> raw.asStringSet()
        raw is JSONArray -> raw.asStringSet()
        else -> raw
    }

    // ------------------------------------------------------------ helpers

    private fun jsonValue(value: Any?): Any? = when (value) {
        null -> null
        is Set<*> -> JSONArray(value.toList())
        else -> value
    }

    private fun jsonArray(raw: String?): JSONArray =
        if (raw.isNullOrBlank()) {
            JSONArray()
        } else {
            runCatching { JSONArray(raw) }.getOrElse { JSONArray() }
        }

    private fun Any?.asStringSet(): Set<String> = when (this) {
        null, JSONObject.NULL -> emptySet()
        is Set<*> -> mapNotNullTo(mutableSetOf()) { it?.toString() }
        is Collection<*> -> mapNotNullTo(mutableSetOf()) { it?.toString() }
        is JSONArray -> buildSet {
            for (index in 0 until length()) {
                optString(index).takeIf { it.isNotEmpty() }?.let(::add)
            }
        }
        else -> setOf(toString())
    }

    private fun writeValue(editor: SharedPreferences.Editor, key: String, value: Any) {
        when (value) {
            is String -> editor.putString(key, value)
            is Boolean -> editor.putBoolean(key, value)
            is Int -> editor.putInt(key, value)
            is Long -> editor.putLong(key, value)
            is Float -> editor.putFloat(key, value)
            is Double -> editor.putFloat(key, value.toFloat())
            is Set<*> -> editor.putStringSet(key, value.mapNotNullTo(mutableSetOf()) { it?.toString() })
            else -> editor.putString(key, value.toString())
        }
    }
}
