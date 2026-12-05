package dev.jude.assistant.conversation

import dev.jude.contracts.Card

/** One stored action badge: what ran or what the user approved, plus its structured detail. */
data class StoredChip(
    val text: String,
    val ok: Boolean,
    val detail: ActionDetail? = null,
    /** Set when the badge opens an earlier conversation instead of expanding a detail. */
    val conversationId: String? = null,
)

/** One stored transcript entry. Chips are action badges kept inline with the text turns. */
data class StoredMessage(
    val fromUser: Boolean,
    val text: String,
    /** Attachment metadata at send time; the bytes are not persisted on the phone. */
    val attachment: AttachmentMeta? = null,
    val chip: StoredChip? = null,
    /** Usage OpenCode reported for this reply, when it was known. */
    val usage: TurnUsage? = null,
    /** Set while a queued send is waiting, failed, or was cancelled. */
    val delivery: MessageDelivery? = null,
    /** Why the queued send failed; only meaningful with [MessageDelivery.FAILED]. */
    val deliveryError: String? = null,
    /** Outbox request id, so the transcript row can be found after a restart. */
    val requestId: String? = null,
    /** Structured cards shown above the reply; presentation only. */
    val cards: List<Card> = emptyList(),
)

/** A conversation's metadata and its text transcript. */
data class Conversation(
    val id: String,
    val title: String,
    val updatedAt: Long,
    val messages: List<StoredMessage>,
    /** Accumulated usage reported by the backend; zero when no priced turn has run. */
    val costUsd: Double = 0.0,
    val inputTokens: Long = 0,
    val outputTokens: Long = 0,
    val cachedInputTokens: Long = 0,
    /** A local rename, which wins over the title the backend assigns. */
    val titleOverride: String? = null,
    /** Local list preference; never part of the shared transcript. */
    val pinned: Boolean = false,
)
