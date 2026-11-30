package dev.jude.assistant.data

import android.content.SharedPreferences
import androidx.core.content.edit
import dev.jude.contracts.JudeJson
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationStrategy
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray

/**
 * The one codec for values the phone keeps in SharedPreferences.
 *
 * A stored value is written in full rather than in wire-minimal form: an older build, the backup
 * reader, and a person looking at the preferences file all see every field, not just the ones that
 * differed from a default. Decoding stays tolerant through [JudeJson]'s `ignoreUnknownKeys`.
 *
 * Every store stamps a schema version next to its values. A store that changes shape bumps its
 * version and migrates on read; a value written by an older build is decoded leniently, so a
 * missing or unknown field is never a crash.
 */
internal object LocalJson {

    /** Storage config: the wire's tolerance, plus every field written explicitly. */
    private val StorageJson: Json = Json(from = JudeJson) {
        encodeDefaults = true
    }

    /** Key holding a store's schema version; absent on a store written before versioning. */
    fun versionKey(store: String): String = "schema_version_$store"

    fun version(prefs: SharedPreferences, store: String): Int =
        prefs.getInt(versionKey(store), 0)

    /** Records [version] as the store's current shape. Call it after a successful migration. */
    fun stampVersion(prefs: SharedPreferences, store: String, version: Int) {
        prefs.edit { putInt(versionKey(store), version) }
    }

    /** Stamps [version] the first time a store is opened by a build that knows it. */
    fun ensureVersion(prefs: SharedPreferences, store: String, version: Int) {
        if (version(prefs, store) < version) stampVersion(prefs, store, version)
    }

    fun <T> encode(serializer: SerializationStrategy<T>, value: T): String =
        StorageJson.encodeToString(serializer, value)

    fun <T> encodeEach(serializer: KSerializer<T>, values: List<T>): String =
        encode(ListSerializer(serializer), values)

    /** Malformed JSON or a value from a shape that no longer decodes yields [fallback]. */
    fun <T> decode(raw: String?, serializer: DeserializationStrategy<T>, fallback: T): T {
        if (raw.isNullOrBlank()) return fallback
        return runCatching { StorageJson.decodeFromString(serializer, raw) }.getOrDefault(fallback)
    }

    /** Same as [decode] with a null fallback, for values whose absence is meaningful. */
    fun <T : Any> decodeOrNull(raw: String?, serializer: DeserializationStrategy<T>): T? {
        if (raw.isNullOrBlank()) return null
        return runCatching { StorageJson.decodeFromString(serializer, raw) }.getOrNull()
    }

    /**
     * Decodes a stored array one element at a time, so one corrupt row cannot throw away the rest.
     * A malformed document is an empty list.
     */
    fun <T> decodeEach(raw: String?, serializer: KSerializer<T>): List<T> {
        if (raw.isNullOrBlank()) return emptyList()
        val array = runCatching { StorageJson.parseToJsonElement(raw).jsonArray }.getOrNull()
            ?: return emptyList()
        return array.mapNotNull { element ->
            runCatching { StorageJson.decodeFromJsonElement(serializer, element) }.getOrNull()
        }
    }
}
