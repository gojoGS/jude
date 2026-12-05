package dev.jude.assistant.conversation

import dev.jude.assistant.actions.ActionChip
import dev.jude.assistant.backend.ChatAttachment
import dev.jude.contracts.Card



/** Attachment metadata kept with a transcript turn; the bytes live only in the request. */
data class AttachmentMeta(
    val name: String,
    val mime: String? = null,
    val size: Long = 0L,
    /** Stable backend id (content hash) once the file was uploaded; null before/without upload. */
    val id: String? = null,
)

/** Delivery state of a user turn whose send did not complete; null on a normal turn. */
enum class MessageDelivery {
    /** In the outbox, waiting for the backend. */
    WAITING,

    /** The backend answered with a definitive error; retry is manual from the transcript. */
    FAILED,

    /** The user cancelled the queued turn before it was sent. */
    NOT_SENT,
}

/** One rendered conversational turn. Assistant text is replaced in place while it streams. */
data class Message(
    val id: Long,
    val fromUser: Boolean,
    val text: String,
    val chip: ActionChip? = null,
    /** Attachment sent with this turn; only its metadata survives sending. */
    val attachment: AttachmentMeta? = null,
    /** Reported usage of this reply, shown in the meta line; null for user turns. */
    val usage: TurnUsage? = null,
    /** Set while a queued send is waiting, failed, or was cancelled. */
    val delivery: MessageDelivery? = null,
    /** Why the queued send failed; only meaningful with [MessageDelivery.FAILED]. */
    val deliveryError: String? = null,
    /** Outbox request id; identifies the queued turn for cancel, retry, and delivery. */
    val requestId: String? = null,
    /** Structured cards above this assistant turn; empty on user turns and plain replies. */
    val cards: List<Card> = emptyList(),
)

/** Display metadata for a queued attachment; the bytes stay in the request. */
internal fun ChatAttachment.toMeta(): AttachmentMeta = AttachmentMeta(name, mime, size, id)
