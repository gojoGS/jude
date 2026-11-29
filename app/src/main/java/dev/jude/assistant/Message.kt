package dev.jude.assistant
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

/** One row of a structured transcript card; see [TranscriptCard]. */
data class TranscriptCardItem(
    val title: String,
    val detail: String = "",
    val meta: String = "",
    val done: Boolean = false,
    /** Epoch millis the phone formats locally; zero when the row has no time. */
    val startsAt: Long = 0L,
    val endsAt: Long = 0L,
)

/**
 * A compact card drawn above the assistant's text: calendar, timer, list, weather, reminders.
 * Presentation only — the reply sentence stays authoritative and is what gets spoken and exported.
 * [title] is an optional subject (a list name or a place), never the card's own heading.
 */
data class TranscriptCard(
    val kind: String,
    val title: String = "",
    val items: List<TranscriptCardItem> = emptyList(),
    val note: String = "",
    /** Phone-owned id behind the card, so Cancel can name the timer. */
    val refId: Long = 0L,
) {
    companion object {
        const val TIMER = "timer"
        const val ALARM = "alarm"
        const val REMINDERS = "reminders"
        const val EVENTS = "events"
        const val LIST = "list"
        const val WEATHER = "weather"
    }
}

/** Shared card contract to the screen model; rows with no text are dropped, as before. */
internal fun Card.toTranscriptCard(): TranscriptCard = TranscriptCard(
    kind = kind,
    title = title.trim(),
    items = items
        .map {
            TranscriptCardItem(
                title = it.title.trim(),
                detail = it.detail.trim(),
                meta = it.meta.trim(),
                done = it.done,
                startsAt = it.startsAt.coerceAtLeast(0L),
                endsAt = it.endsAt.coerceAtLeast(0L),
            )
        }
        .filter { it.title.isNotEmpty() || it.detail.isNotEmpty() || it.meta.isNotEmpty() },
    note = note.trim(),
    refId = refId.coerceAtLeast(0L),
)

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
    /** Structured card above this assistant turn; null on user turns and plain replies. */
    val card: TranscriptCard? = null,
)

/** Display metadata for a queued attachment; the bytes stay in the request. */
internal fun ChatAttachment.toMeta(): AttachmentMeta = AttachmentMeta(name, mime, size, id)