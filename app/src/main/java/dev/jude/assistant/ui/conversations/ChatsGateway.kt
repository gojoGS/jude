package dev.jude.assistant.ui.conversations

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.jude.assistant.backend.BackendConfig
import dev.jude.assistant.backend.JudeBackend
import dev.jude.assistant.conversation.Conversation
import dev.jude.assistant.conversation.ConversationSummary
import dev.jude.assistant.conversation.ConversationSync
import dev.jude.assistant.data.ConversationRepository
import javax.inject.Inject
import kotlin.coroutines.resume
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Backend and draft access the chats list needs beyond [ConversationRepository].
 *
 * The repository owns local state; this seam owns the two remote actions (pull and title adopt)
 * and keeps tests free of a Context. Everything is suspend: the list is drawn from Room, so a
 * read never blocks the main thread.
 */
internal interface ChatsGateway {

    /** Newest first, metadata and counts only: the list never needs a transcript. */
    suspend fun summaries(): List<ConversationSummary>

    /** One conversation with its transcript, for sharing from the list. */
    suspend fun conversation(conversationId: String): Conversation?

    /** The thread the assistant talks to; equal to [activeId]. */
    suspend fun active(): Conversation

    suspend fun activeId(): String

    /** The saved composer draft, or null when there is none. */
    suspend fun draft(conversationId: String): String?

    /** Merges newer backend snapshots; true when the local store changed. */
    suspend fun pull(): Boolean

    /** Adopts OpenCode titles unless the user renamed the thread here; true when one changed. */
    suspend fun syncTitles(): Boolean

    /** Removes a conversation locally and on the backend; false for the active one. */
    suspend fun delete(conversationId: String): Boolean

    suspend fun setPinned(conversationId: String, pinned: Boolean)
}

internal class ChatsGatewayImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: ConversationRepository,
    private val sync: ConversationSync,
) : ChatsGateway {

    override suspend fun summaries(): List<ConversationSummary> =
        repository.observeSummaries().first()

    override suspend fun conversation(conversationId: String): Conversation? =
        repository.observe(conversationId).first()

    override suspend fun active(): Conversation = repository.observeActive().first()

    override suspend fun activeId(): String = repository.activeId()

    override suspend fun draft(conversationId: String): String? =
        repository.draft(conversationId).takeIf { it.isNotBlank() }

    override suspend fun pull(): Boolean = sync.pullAll()

    override suspend fun syncTitles(): Boolean {
        val config = BackendConfig(context)
        if (!config.isConfigured) return false
        val titles = suspendCancellableCoroutine { continuation ->
            JudeBackend(config.connection).sessionTitles { assigned ->
                if (continuation.isActive) continuation.resume(assigned)
            }
        }
        if (titles.isEmpty()) return false
        val local = repository.observeSummaries().first().associateBy { it.id }
        var changed = false
        for ((id, title) in titles) {
            // A rename on this phone wins over the title OpenCode assigns later.
            if (local[id]?.titleOverride == null) {
                val updated = repository.updateTitle(id, title)
                if (updated != null) {
                    repository.push(updated)
                    changed = true
                }
            }
        }
        return changed
    }

    override suspend fun delete(conversationId: String): Boolean =
        repository.delete(conversationId)

    override suspend fun setPinned(conversationId: String, pinned: Boolean) =
        repository.setPinned(conversationId, pinned)
}
