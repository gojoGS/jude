package dev.jude.assistant

import android.content.Context
import org.json.JSONObject


/** List metadata kept outside the transcript: local title overrides and pinned ids. */
data class ConversationMeta(
    val titles: Map<String, String> = emptyMap(),
    val pinned: Set<String> = emptySet(),
)

/**
 * Local-only conversation list metadata in SharedPreferences (file `jude_conversation_meta`).
 *
 * A rename must survive the OpenCode title sync and a restart, so it lives here instead of the
 * transcript JSON the backend also owns. Pins are local preferences for the same reason.
 */
object ConversationMetaStore {

    private const val PREFS = "jude_conversation_meta"
    private const val KEY_TITLES = "titles"
    private const val KEY_PINNED = "pinned"

    private val lock = Any()

    fun meta(context: Context): ConversationMeta = synchronized(lock) { read(context) }

    fun titleOverride(context: Context, id: String): String? = meta(context).titles[id]

    /** A blank title removes the override, so the synced title is used again. */
    fun setTitleOverride(context: Context, id: String, title: String?) {
        val clean = title?.trim().orEmpty()
        synchronized(lock) {
            val current = read(context)
            val titles = current.titles.toMutableMap()
            if (clean.isEmpty()) titles.remove(id) else titles[id] = clean
            write(context, current.copy(titles = titles))
        }
    }

    fun setPinned(context: Context, id: String, pinned: Boolean) {
        synchronized(lock) {
            val current = read(context)
            val pinnedIds = current.pinned.toMutableSet()
            if (pinned) pinnedIds.add(id) else pinnedIds.remove(id)
            write(context, current.copy(pinned = pinnedIds))
        }
    }

    /** Drops both values when a conversation is deleted. */
    fun clear(context: Context, id: String) {
        synchronized(lock) {
            val current = read(context)
            if (id !in current.titles && id !in current.pinned) return
            write(
                context,
                current.copy(
                    titles = current.titles - id,
                    pinned = current.pinned - id,
                ),
            )
        }
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun read(context: Context): ConversationMeta {
        val prefs = prefs(context)
        val titles = runCatching {
            val raw = prefs.getString(KEY_TITLES, null) ?: return@runCatching emptyMap()
            val json = JSONObject(raw)
            buildMap {
                val keys = json.keys()
                while (keys.hasNext()) {
                    val id = keys.next()
                    val title = json.optString(id).trim()
                    if (id.isNotBlank() && title.isNotEmpty()) put(id, title)
                }
            }
        }.getOrDefault(emptyMap())
        val pinned = prefs.getStringSet(KEY_PINNED, null)
            ?.filter { it.isNotBlank() }
            ?.toSet()
            .orEmpty()
        return ConversationMeta(titles = titles, pinned = pinned)
    }

    private fun write(context: Context, meta: ConversationMeta) {
        val titles = JSONObject()
        for ((id, title) in meta.titles) titles.put(id, title)
        prefs(context).edit()
            .putString(KEY_TITLES, titles.toString())
            .putStringSet(KEY_PINNED, meta.pinned)
            .apply()
    }
}
