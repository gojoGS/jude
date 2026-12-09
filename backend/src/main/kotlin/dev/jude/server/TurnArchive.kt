package dev.jude.server

import dev.jude.contracts.Card
import dev.jude.contracts.ChatMessage
import dev.jude.contracts.SnapshotLimits
import dev.jude.contracts.UsageStats

/**
 * Writes one completed reply into the backend transcript even when the phone's stream was gone.
 *
 * The phone already treats the backend snapshot as a recoverable copy: [ChatMessage.requestId]
 * round-trips through the snapshot, so the reply is inserted after its user turn and a repeated
 * archive for the same request is a no-op. The next `GET /conversations` pull on the phone sees a
 * newer `updatedAt` and merges it into the local transcript.
 */
internal suspend fun archiveTurn(
    database: Database,
    conversationId: String,
    requestId: String,
    userText: String,
    reply: String,
    cards: List<Card>,
    usage: UsageStats?,
) {
    if (requestId.isBlank()) return
    if (reply.isBlank() && cards.isEmpty()) return

    val existing = database.listConversations().firstOrNull { it.id == conversationId }
    val messages = existing?.messages.orEmpty()
    // The phone may have pushed the reply before this runs; never append it twice. The phone's
    // normal finish path predates request ids on assistant turns, so the trailing text is the
    // fallback when the last assistant message is the same answer.
    if (messages.any { !it.fromUser && it.requestId == requestId }) return
    val lastAssistant = messages.lastOrNull { !it.fromUser }
    if (lastAssistant != null && lastAssistant.requestId == null && lastAssistant.text == reply) return

    val userIndex = messages.indexOfLast { it.fromUser && it.requestId == requestId }
    val withUser = if (userIndex >= 0) {
        messages
    } else {
        messages + ChatMessage(fromUser = true, text = userText, requestId = requestId)
    }
    val insertAt = if (userIndex >= 0) {
        // Keep chips that belong to this turn above the reply, matching the phone's layout.
        var index = userIndex + 1
        while (index < withUser.size && withUser[index].chip != null) index++
        index
    } else {
        withUser.size
    }
    val updated = withUser.toMutableList().apply {
        add(
            insertAt.coerceIn(0, size),
            ChatMessage(
                fromUser = false,
                text = reply,
                requestId = requestId,
                cards = cards,
                usage = usage,
            ),
        )
    }.takeLast(SnapshotLimits.MAX_MESSAGES)

    database.putSnapshot(
        conversationId = conversationId,
        snapshot = Database.Snapshot(
            title = existing?.title?.takeIf { it.isNotBlank() } ?: "New conversation",
            // Stay ahead of the phone's last push, but do not jump far into clock skew.
            updatedAt = maxOf((existing?.updatedAt ?: 0L) + 1L, System.currentTimeMillis()),
            messages = updated,
        ),
    )
}
