package dev.jude.assistant.data

import android.content.Context
import androidx.room.withTransaction
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.jude.assistant.conversation.Conversation
import dev.jude.assistant.conversation.ConversationCodec
import dev.jude.assistant.conversation.OutboxCodec
import dev.jude.assistant.conversation.OutboxEntry
import dev.jude.assistant.data.LocalJson
import dev.jude.assistant.data.db.AppStateEntity
import dev.jude.assistant.data.db.ConversationEntity
import dev.jude.assistant.data.db.JudeDatabase
import dev.jude.assistant.data.db.toEntity
import dev.jude.assistant.data.db.toMessageEntities
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

/**
 * One-way import of the SharedPreferences stores this app shipped before Room.
 *
 * The import runs exactly once per install, before any repository or queue read, and writes the
 * transcripts, the active id, local titles and pins, and the offline queue in one transaction. The
 * preference files are deleted only after the commit, so a crash leaves the source readable and
 * the next start retries. A partially imported database is never merged twice: an existing
 * conversation id wins, and outbox entries are inserted by id.
 */
@Singleton
class LegacyStoresImport @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: JudeDatabase,
) {

    private val mutex = Mutex()

    @Volatile
    private var imported = false

    /** Cheap after the first call; safe to await from every repository entry point. */
    suspend fun ensureImported() {
        if (imported) return
        mutex.withLock {
            if (imported) return
            importOnce()
            imported = true
        }
    }

    private suspend fun importOnce() {
        val conversations = Preferences.of(context, CONVERSATIONS)
        val meta = Preferences.of(context, META)
        val outbox = Preferences.of(context, OUTBOX)
        val hasSource = conversations.all.isNotEmpty() ||
            meta.all.isNotEmpty() ||
            outbox.all.isNotEmpty()
        if (!hasSource) {
            imported = true
            return
        }

        val restored = readConversations(conversations)
        val titles = readTitles(meta)
        val pinned = meta.getStringSet(KEY_PINNED, emptySet()).orEmpty()
        val queued = OutboxCodec.decode(outbox.getString(KEY_OUTBOX, null))

        database.withTransaction {
            if (database.conversationDao().count() == 0) {
                restored.forEach { conversation ->
                    database.conversationDao().insertConversation(
                        conversation.toEntity().copy(
                            titleOverride = titles[conversation.id],
                            pinned = conversation.id in pinned,
                        ),
                    )
                    database.messageDao().insertMessages(conversation.toMessageEntities())
                }
                val active = conversations.getString(KEY_ACTIVE, null)
                val selected = active?.takeIf { id -> restored.any { it.id == id } }
                    ?: restored.maxByOrNull { it.updatedAt }?.id
                database.conversationDao().putAppState(
                    AppStateEntity(activeConversationId = selected),
                )
            }
            if (database.outboxDao().count() == 0) {
                queued.forEach { entry -> importOutbox(entry) }
            }
        }

        // The commit is durable; the source is only now safe to drop.
        deletePrefs(CONVERSATIONS)
        deletePrefs(META)
        deletePrefs(OUTBOX)
    }

    private suspend fun importOutbox(entry: OutboxEntry) {
        database.outboxDao().insert(entry.toEntity())
    }

    /**
     * Decodes the per-conversation values, and the pre-split whole-store array when an old build
     * wrote one. Malformed values are skipped rather than failing the whole import.
     */
    private fun readConversations(prefs: Preferences): List<Conversation> {
        val perConversation = prefs.all.entries
            .filter { (key, _) -> ConversationCodec.isConversationKey(key) }
            .mapNotNull { (_, value) ->
                (value as? String)?.let(ConversationCodec::decode)
            }
        val legacy = ConversationCodec.parseLegacy(prefs.getString(KEY_LEGACY, null))
        return (perConversation + legacy)
            .filter { it.id.isNotBlank() }
            .groupBy { it.id }
            .mapNotNull { (_, copies) -> copies.maxByOrNull { it.updatedAt } }
    }

    private fun readTitles(prefs: Preferences): Map<String, String> {
        val raw = prefs.getString(KEY_TITLES, null) ?: return emptyMap()
        val titles = LocalJson.decode(
            raw,
            MapSerializer(String.serializer(), String.serializer()),
            emptyMap(),
        )
        return titles.mapNotNull { (id, title) ->
            val clean = title.trim()
            if (id.isBlank() || clean.isEmpty()) null else id to clean
        }.toMap()
    }

    private fun deletePrefs(name: String) {
        runCatching { context.deleteSharedPreferences(name) }
    }

    /** The values a preference file held before it was deleted. */
    private class Preferences(val all: Map<String, *>) {
        fun getString(key: String, fallback: String?): String? =
            all[key] as? String ?: fallback

        @Suppress("UNCHECKED_CAST")
        fun getStringSet(key: String, fallback: Set<String>): Set<String>? =
            all[key] as? Set<String> ?: fallback

        companion object {
            fun of(context: Context, name: String): Preferences = Preferences(
                context.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE).all,
            )
        }
    }

    private companion object {
        const val CONVERSATIONS = "jude_conversations"
        const val META = "jude_conversation_meta"
        const val OUTBOX = "jude_outbox"

        /** Keys in the three old preference files. */
        const val KEY_LEGACY = ConversationCodec.KEY_LEGACY
        const val KEY_ACTIVE = ConversationCodec.KEY_ACTIVE
        const val KEY_TITLES = "titles"
        const val KEY_PINNED = "pinned"
        const val KEY_OUTBOX = "entries"
    }
}
