package dev.jude.assistant.capture

/**
 * One place for the attachment limits the phone and the backend share: the backend rejects an
 * upload above 8 MB, so the app must reject it before encoding a ~11 MB Base64 request.
 */
object AttachmentLimits {

    /** Shared with the backend attachment store through `dev.jude.contracts.AttachmentLimits`. */
    const val MAX_BYTES: Long = dev.jude.contracts.AttachmentLimits.MAX_BYTES

    /** A share can carry many images; only a few are worth reading into memory. */
    const val MAX_SHARE_IMAGES: Int = 5

    /** Empty files are invalid too: the backend rejects zero bytes. */
    fun withinCap(bytes: Long): Boolean = bytes in 1..MAX_BYTES

    fun tooLarge(bytes: Long): Boolean = bytes > MAX_BYTES

    fun tooLargeMessage(): String = "Attachment is too large (max 8 MB)"
}
