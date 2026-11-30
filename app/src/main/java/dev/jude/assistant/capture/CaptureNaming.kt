package dev.jude.assistant.capture

/**
 * Deterministic names for files Jude creates itself. Kept out of the activities so the naming rules
 * can be checked without an Android device, and so cache cleanup can recognize Jude's own files.
 */
object CaptureNaming {

    private const val PHOTO_PREFIX = "photo-"
    private const val SCREENSHOT_PREFIX = "screenshot-"
    private const val SHARE_PREFIX = "share-"

    fun photo(now: Long): String = "$PHOTO_PREFIX$now.jpg"

    fun screenshot(now: Long): String = "$SCREENSHOT_PREFIX$now.png"

    /** One name per shared image; the extension is already normalized by [ShareTarget]. */
    fun sharedImage(now: Long, index: Int, extension: String): String {
        val safeIndex = index.coerceIn(0, AttachmentLimits.MAX_SHARE_IMAGES - 1)
        val safeExtension = extension.trim().trimStart('.').lowercase()
        return "$SHARE_PREFIX$now-$safeIndex." + safeExtension.ifEmpty { "img" }
    }

    /** True for names created by this object, used by cache cleanup. */
    fun isCaptureName(name: String): Boolean =
        name.startsWith(PHOTO_PREFIX) ||
            name.startsWith(SCREENSHOT_PREFIX) ||
            name.startsWith(SHARE_PREFIX)
}
