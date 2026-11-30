package dev.jude.assistant.data

import dev.jude.assistant.conversation.Conversation

/**
 * The backend side of a local conversation write.
 *
 * The repository only ever schedules work here, so local storage has no network dependency and a
 * test can record pushes without an HTTP client. [dev.jude.assistant.conversation.ConversationSync] is the
 * production implementation.
 */
interface ConversationPusher {

    /** Schedules a debounced snapshot push for a conversation whose local state changed. */
    fun enqueue(conversation: Conversation)

    /** Removes the conversation (and its session) on the backend. */
    fun delete(conversationId: String)

    /** Pulls every conversation the backend knows and merges newer snapshots. */
    suspend fun pullAll(): Boolean
}
