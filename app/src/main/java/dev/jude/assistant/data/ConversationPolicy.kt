package dev.jude.assistant.data

import dev.jude.assistant.conversation.Conversation
import dev.jude.assistant.conversation.ConversationCodec

/**
 * Pure transcript rules that are the same whatever the storage engine is.
 *
 * Keeping them here, free of Room and Android, pins the one behavior a user can notice: which
 * empty thread is a leftover stub. Conversation count is deliberately unbounded — the phone keeps
 * every thread it is given, and nothing is dropped to make room.
 */
object ConversationPolicy {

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
}
