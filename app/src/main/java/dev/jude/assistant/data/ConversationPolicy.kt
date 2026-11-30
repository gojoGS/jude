package dev.jude.assistant.data

import dev.jude.assistant.conversation.Conversation
import dev.jude.assistant.conversation.ConversationCodec

/**
 * Pure transcript rules that are the same whatever the storage engine is.
 *
 * Keeping them here, free of Room and Android, pins the two behaviors a user can notice: which
 * empty thread is a leftover stub, and which conversation falls out when the cap is reached.
 */
object ConversationPolicy {

    const val MAX_CONVERSATIONS = ConversationCodec.MAX_CONVERSATIONS
    const val MAX_MESSAGES = ConversationCodec.MAX_MESSAGES
    const val INITIAL_TITLE = ConversationCodec.INITIAL_TITLE

    /**
     * A thread opened and left before its first turn: no messages, the placeholder title, no
     * composer draft, no rename, and no pin.
     */
    fun isUntouchedEmpty(conversation: Conversation, hasDraft: Boolean): Boolean =
        conversation.messages.isEmpty() &&
            conversation.title == INITIAL_TITLE &&
            conversation.titleOverride == null &&
            !conversation.pinned &&
            !hasDraft

    /**
     * Ids that keep [existing] within the cap: the oldest by update time, as many as the list
     * exceeds the cap, never the protected one.
     */
    fun evictedIds(existing: List<Conversation>, protectedId: String? = null): List<String> {
        val excess = existing.size - MAX_CONVERSATIONS
        if (excess <= 0) return emptyList()
        return existing
            .filter { it.id != protectedId }
            .sortedBy { it.updatedAt }
            .take(excess)
            .map { it.id }
    }
}
