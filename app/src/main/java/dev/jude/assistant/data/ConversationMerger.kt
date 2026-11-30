package dev.jude.assistant.data

import androidx.room.withTransaction
import dev.jude.assistant.conversation.Conversation
import dev.jude.assistant.data.db.ConversationDao
import dev.jude.assistant.data.db.JudeDatabase
import dev.jude.assistant.data.db.toEntity
import dev.jude.assistant.data.db.toMessageEntities
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Last-writer-wins merge of backend transcripts into Room.
 *
 * A remote conversation replaces the local one only when its `updatedAt` is newer; conversations
 * created offline are left alone because the backend has never seen them. The backend may know
 * usage this phone does not, so the larger aggregate is kept even when the transcript is older.
 * Remote data is never pushed back.
 */
@Singleton
class ConversationMerger @Inject constructor(
    private val database: JudeDatabase,
    private val dao: ConversationDao,
) {

    private val messages = database.messageDao()

    suspend fun merge(remote: List<Conversation>): Boolean {
        val incoming = remote
            .filter { it.id.isNotBlank() && it.updatedAt > 0L }
            // A message-less placeholder with the initial title is an abandoned stub, not
            // history: a pull must not bring back one this phone has dropped.
            .filterNot {
                it.messages.isEmpty() && it.title == ConversationPolicy.INITIAL_TITLE
            }
            .groupBy { it.id }
            .mapNotNull { (_, copies) -> copies.maxByOrNull { it.updatedAt } }
        if (incoming.isEmpty()) return false

        return database.withTransaction {
            val local = dao.loadAll().associateBy { it.conversation.id }
            var changed = false
            for (conversation in incoming) {
                val stored = local[conversation.id]
                if (stored != null && conversation.updatedAt <= stored.conversation.updatedAt) {
                    val usage = stored.conversation.copy(
                        costUsd = maxOf(stored.conversation.costUsd, conversation.costUsd),
                        inputTokens = maxOf(
                            stored.conversation.inputTokens,
                            conversation.inputTokens,
                        ),
                        outputTokens = maxOf(
                            stored.conversation.outputTokens,
                            conversation.outputTokens,
                        ),
                        cachedInputTokens = maxOf(
                            stored.conversation.cachedInputTokens,
                            conversation.cachedInputTokens,
                        ),
                    )
                    if (usage != stored.conversation) {
                        dao.updateConversation(usage)
                        changed = true
                    }
                    continue
                }
                val merged = conversation.toEntity().copy(
                    titleOverride = stored?.conversation?.titleOverride,
                    pinned = stored?.conversation?.pinned ?: false,
                )
                if (stored == null) {
                    dao.insertConversation(merged)
                } else {
                    dao.updateConversation(merged)
                }
                messages.deleteMessages(conversation.id)
                messages.insertMessages(
                    conversation.messages
                        .takeLast(ConversationPolicy.MAX_MESSAGES)
                        .mapIndexed { index, message -> message.toEntity(conversation.id, index.toLong()) },
                )
                changed = true
            }
            if (!changed) return@withTransaction false

            val all = dao.loadAll()
            val excess = all.size - ConversationPolicy.MAX_CONVERSATIONS
            if (excess > 0) {
                val active = dao.activeId()
                all.filter { it.conversation.id != active }
                    .sortedBy { it.conversation.updatedAt }
                    .take(excess)
                    .forEach { dao.deleteConversation(it.conversation.id) }
            }
            val active = dao.activeId()
            if (active == null || !dao.exists(active)) {
                dao.setActive(dao.idsNewestFirst().firstOrNull())
            }
            true
        }
    }
}
