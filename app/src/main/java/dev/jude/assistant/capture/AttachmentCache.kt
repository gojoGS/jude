package dev.jude.assistant.capture

import android.content.Context
import android.webkit.MimeTypeMap
import dev.jude.assistant.conversation.AttachmentMeta
import java.io.File
import java.util.Locale

/**
 * Content-addressed cache for attachment bytes fetched from the backend.
 *
 * Files are named after the backend's SHA-256 id, which is validated before it can become part of
 * a path. There is no expiry: the same id always refers to the same bytes.
 */
object AttachmentCache {

    private const val DIR = "attachments"

    /** Backend ids are lowercase SHA-256 hex; anything else never reaches the filesystem. */
    private val ID_PATTERN = Regex("^[0-9a-f]{64}$")

    fun isValidId(id: String?): Boolean = id != null && ID_PATTERN.matches(id)

    /** Deterministic download target, or null when the attachment has no usable backend id. */
    fun fileFor(context: Context, attachment: AttachmentMeta): File? {
        val id = attachment.id
        if (!isValidId(id)) return null
        return File(attachmentDir(context), id + extension(attachment))
    }

    /** The cached copy, only once a finished download is actually on disk. */
    fun existing(context: Context, attachment: AttachmentMeta): File? {
        val file = fileFor(context, attachment) ?: return null
        return file.takeIf { it.isFile && it.length() > 0L }
    }

    /** Human-friendly name for messages and logs; never used as part of a path. */
    fun displayName(attachment: AttachmentMeta): String {
        val base = attachment.name
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(Regex("[^A-Za-z0-9._ -]"), "_")
            .trim()
            .take(80)
        return base.ifBlank { attachment.id?.take(12) ?: "attachment" }
    }

    private fun attachmentDir(context: Context): File =
        File(context.filesDir, DIR).apply { mkdirs() }

    /**
     * Keeps the original suffix when it is safe, so viewers that rely on the file name still
     * recognize the format; the MIME type is passed separately as the primary hint.
     */
    private fun extension(attachment: AttachmentMeta): String {
        val name = attachment.name
        if (name.indexOf('.') > 0) {
            val suffix = name.substringAfterLast('.')
            if (suffix.length in 1..8 && suffix.all { it.isLetterOrDigit() }) {
                return "." + suffix.lowercase(Locale.US)
            }
        }
        val mime = attachment.mime
        if (!mime.isNullOrBlank()) {
            val suffix = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
            if (!suffix.isNullOrBlank() &&
                suffix.length in 1..8 &&
                suffix.all { it.isLetterOrDigit() }
            ) {
                return "." + suffix.lowercase(Locale.US)
            }
        }
        return ""
    }
}
