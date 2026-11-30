package dev.jude.assistant.platform

import dev.jude.assistant.capture.AttachmentLimits


/**
 * What a share intent carries, reduced to the two things the conversation composer understands:
 * draft text and local image paths. Parsing stays free of Android types so it can be unit tested;
 * [ShareActivity] resolves the real URIs and copies the bytes.
 */
object ShareTarget {

    const val ACTION_SEND = "android.intent.action.SEND"
    const val ACTION_SEND_MULTIPLE = "android.intent.action.SEND_MULTIPLE"

    private val IMAGE_EXTENSIONS = mapOf(
        "image/jpeg" to "jpg",
        "image/jpg" to "jpg",
        "image/png" to "png",
        "image/webp" to "webp",
        "image/gif" to "gif",
        "image/heic" to "heic",
        "image/heif" to "heif",
        "image/bmp" to "bmp",
    )

    data class SharedContent(
        val text: String,
        val imageUris: List<String>,
    ) {
        val isEmpty: Boolean get() = text.isEmpty() && imageUris.isEmpty()
    }

    fun isImageMime(mime: String?): Boolean =
        mime?.trim()?.lowercase()?.startsWith("image/") == true

    fun isTextMime(mime: String?): Boolean {
        val value = mime?.trim()?.lowercase() ?: return false
        return value == "text/plain" || value.startsWith("text/")
    }

    /** Safe file suffix for a shared image; unknown types become a generic `img` file. */
    fun extensionForMime(mime: String?): String {
        val normalized = mime?.trim()?.lowercase().orEmpty()
        return IMAGE_EXTENSIONS[normalized] ?: "img"
    }

    /** Only URIs a content resolver can actually open are worth copying. */
    fun isReadableUri(value: String?): Boolean {
        val raw = value?.trim().orEmpty()
        if (raw.isEmpty()) return false
        val scheme = raw.substringBefore(':', "").lowercase()
        return scheme == "content" || scheme == "file"
    }

    /**
     * Picks the useful extras from a share intent. `stream` and `streams` are already stringified
     * URIs; anything unreadable is dropped instead of failing the whole share.
     */
    fun read(
        action: String?,
        type: String?,
        text: String?,
        stream: String?,
        streams: List<String>?,
    ): SharedContent {
        if (action != ACTION_SEND && action != ACTION_SEND_MULTIPLE) {
            return SharedContent("", emptyList())
        }
        val draft = text?.trim().orEmpty()
        val images = when (action) {
            ACTION_SEND -> {
                val single = stream?.trim()
                if (single != null && isReadableUri(single) && imageMimeOrUnknown(type, single)) {
                    listOf(single)
                } else {
                    emptyList()
                }
            }
            ACTION_SEND_MULTIPLE -> {
                if (!isImageMime(type)) {
                    emptyList()
                } else {
                    streams.orEmpty()
                        .map { it.trim() }
                        .filter { isReadableUri(it) }
                        .distinct()
                }
            }
            else -> emptyList()
        }
        return SharedContent(
            text = draft.take(4_000),
            imageUris = images.take(AttachmentLimits.MAX_SHARE_IMAGES),
        )
    }

    /**
     * A share intent without a MIME type still usually has an image stream; let the content
     * resolver reject anything that is not actually an image.
     */
    private fun imageMimeOrUnknown(type: String?, stream: String): Boolean =
        isImageMime(type) || type.isNullOrBlank() || type == "*/*"
}
