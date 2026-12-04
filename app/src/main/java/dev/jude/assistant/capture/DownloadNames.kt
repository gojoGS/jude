package dev.jude.assistant.capture

import dev.jude.assistant.conversation.AttachmentMeta
import java.io.File

/**
 * Destination names for files the agent saved into Jude's attachment store. The download folder is
 * public on Android 10+, so the file stays visible after Jude is gone.
 */
object DownloadNames {
    const val FOLDER = "Jude"

    /** [cached] is the attachment cache file, whose name carries the suffix the display name lacks. */
    fun forAttachment(attachment: AttachmentMeta, cached: File): String {
        val base = AttachmentCache.displayName(attachment)
        if (base.substringAfterLast('.', "").isNotEmpty()) return base
        val suffix = cached.name.substringAfterLast('.', "")
        return if (suffix.isNotEmpty()) "$base.$suffix" else base
    }
}
