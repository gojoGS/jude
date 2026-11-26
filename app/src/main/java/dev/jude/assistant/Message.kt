package dev.jude.assistant

/** Attachment metadata kept with a transcript turn; the bytes live only in the request. */
data class AttachmentMeta(
    val name: String,
    val mime: String? = null,
    val size: Long = 0L,
    /** Stable backend id (content hash) once the file was uploaded; null before/without upload. */
    val id: String? = null,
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
)

/** Display metadata for a queued attachment; the bytes stay in the request. */
internal fun ChatAttachment.toMeta(): AttachmentMeta = AttachmentMeta(name, mime, size, id)
