package dev.jude.assistant

import android.content.SharedPreferences
import dev.jude.contracts.JudeJson
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerializationStrategy

/**
 * The one codec for values the phone keeps in SharedPreferences.
 *
 * Every store stamps a schema version next to its values. A store that changes shape bumps its
 * version and migrates on read; a value written by an older build is decoded leniently by
 * [JudeJson], so a missing or unknown field is never a crash.
 */
internal object LocalJson {

    /** Key holding a store's schema version; absent on a store written before versioning. */
    fun versionKey(store: String): String = "schema_version_$store"

    fun version(prefs: SharedPreferences, store: String): Int =
        prefs.getInt(versionKey(store), 0)

    /** Records [version] as the store's current shape. Call it after a successful migration. */
    fun stampVersion(prefs: SharedPreferences, store: String, version: Int) {
        prefs.edit().putInt(versionKey(store), version).apply()
    }

    fun <T> encode(serializer: SerializationStrategy<T>, value: T): String =
        JudeJson.encodeToString(serializer, value)

    /** Malformed JSON or a value from a shape that no longer decodes yields [fallback]. */
    fun <T> decode(raw: String?, serializer: DeserializationStrategy<T>, fallback: T): T {
        if (raw.isNullOrBlank()) return fallback
        return runCatching { JudeJson.decodeFromString(serializer, raw) }.getOrDefault(fallback)
    }

    /** Same as [decode] with a null fallback, for values whose absence is meaningful. */
    fun <T : Any> decodeOrNull(raw: String?, serializer: DeserializationStrategy<T>): T? {
        if (raw.isNullOrBlank()) return null
        return runCatching { JudeJson.decodeFromString(serializer, raw) }.getOrNull()
    }
}
