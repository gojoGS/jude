package dev.jude.assistant.capture

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Base64
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.core.content.FileProvider
import dev.jude.assistant.R
import dev.jude.assistant.backend.ChatAttachment
import dev.jude.assistant.backend.JudeBackend
import dev.jude.assistant.conversation.AttachmentMeta
import dev.jude.assistant.diagnostics.EventLog
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.Locale

/**
 * Owns the pending attachment: the worker-thread read with its size limit and the cached copy
 * viewer. The picker itself stays on the screen, because an activity result launcher must be
 * registered by the activity; [choose] takes the launch action and only owns the failure copy.
 *
 * Bytes are Base64 encoded once and kept in memory only, so the phone never persists a copy and
 * the backend can build a `data:` URL. [pending] changes only through [load]/[clear]/[restore], and
 * the screen is told to redraw through [Callbacks]. This object is retained across configuration
 * changes, so the bytes survive a rotation that used to drop them.
 */
internal class AttachmentFlow(
    private val context: Context,
    private val backend: () -> JudeBackend,
    private val callbacks: Callbacks,
) {

    interface Callbacks {
        fun onPendingChanged()

        fun onError(message: String)
    }

    var pending: ChatAttachment? = null
        private set

    /** Attachment ids with a download in flight, so repeated taps do not fetch twice. */
    private val downloading = mutableSetOf<String>()

    private val handler = Handler(Looper.getMainLooper())

    /** Opens the system picker; the screen supplies the launcher, which only it can register. */
    fun choose(launch: (Array<String>) -> Unit) {
        runCatching { launch(MIME_TYPES) }
            .onFailure { callbacks.onError("No file picker available") }
    }

    fun clear() {
        pending = null
        callbacks.onPendingChanged()
    }

    /**
     * Restores the metadata saved across process death. The bytes were memory-only and are gone, so
     * only an attachment the backend already stored (an id survives) is usable again.
     */
    fun restore(meta: AttachmentMeta?) {
        pending = meta
            ?.takeIf { !it.id.isNullOrBlank() }
            ?.let { ChatAttachment(it.name, it.mime ?: "application/octet-stream", it.size, "", it.id) }
    }

    /**
     * Reads the chosen document on a worker thread. The bytes are Base64 encoded once and kept in
     * memory only, so the phone never persists a copy and the backend can build a `data:` URL.
     */
    fun load(uri: Uri) {
        Thread {
            val result = runCatching { read(uri) }
            handler.post {
                result.onSuccess { attachment ->
                    pending = attachment
                    callbacks.onPendingChanged()
                }.onFailure { e ->
                    callbacks.onError(e.message ?: "Could not read attachment")
                }
            }
        }.start()
    }

    private fun read(uri: Uri): ChatAttachment {
        var name = uri.lastPathSegment?.substringAfterLast('/').orEmpty().ifBlank { "attachment" }
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (index >= 0) {
                            cursor.getString(index)?.takeIf { it.isNotBlank() }?.let { name = it }
                        }
                    }
                }
        }
        // A file:// URI (camera output, screenshot, shared copy) has no content resolver MIME
        // type, so the extension is the only hint the backend needs to build a data: URL.
        val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()
            ?: mimeFromName(name)
            ?: "application/octet-stream"
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IllegalArgumentException("Could not open attachment")
        val bytes = input.use { stream ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            var total = 0
            while (true) {
                val read = stream.read(buffer)
                if (read < 0) break
                total += read
                if (AttachmentLimits.tooLarge(total.toLong())) {
                    throw IllegalArgumentException(AttachmentLimits.TOO_LARGE_MESSAGE)
                }
                out.write(buffer, 0, read)
            }
            out.toByteArray()
        }
        require(bytes.isNotEmpty()) { "The selected file is empty" }
        return ChatAttachment(
            name = name.take(120),
            mime = mime,
            size = bytes.size.toLong(),
            base64 = Base64.encodeToString(bytes, Base64.NO_WRAP),
        )
    }

    private fun mimeFromName(name: String): String? {
        val suffix = name.substringAfterLast('.', "").lowercase(Locale.US)
        if (suffix.isEmpty()) return null
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(suffix)
    }

    /**
     * Opens the cached copy when one exists; otherwise downloads it once, then opens it. The bytes
     * are the only thing this screen ever writes to disk, under an id the backend already owns.
     */
    fun open(activity: Activity, attachment: AttachmentMeta) {
        withCached(activity, attachment) { file -> openCached(activity, file, attachment) }
    }

    /** Saves a file the agent produced into public Downloads/Jude, then opens it when possible. */
    fun save(activity: Activity, attachment: AttachmentMeta) {
        withCached(activity, attachment) { file -> saveCached(activity, file, attachment) }
    }

    private fun withCached(activity: Activity, attachment: AttachmentMeta, ready: (File) -> Unit) {
        val cached = AttachmentCache.existing(activity, attachment)
        if (cached != null) {
            ready(cached)
            return
        }
        val target = AttachmentCache.fileFor(activity, attachment)
        val id = attachment.id
        if (target == null || id == null) {
            Toast.makeText(
                activity,
                activity.getString(R.string.attachment_no_stored_copy),
                Toast.LENGTH_SHORT,
            ).show()
            return
        }
        if (!downloading.add(id)) return
        Toast.makeText(
            activity,
            activity.getString(R.string.attachment_downloading),
            Toast.LENGTH_SHORT,
        ).show()
        backend().downloadAttachment(id, target) { result ->
            handler.post {
                downloading.remove(id)
                if (activity.isFinishing || activity.isDestroyed) return@post
                result.onSuccess {
                    val file = AttachmentCache.existing(activity, attachment)
                    if (file == null) {
                        callbacks.onError("Could not download attachment: the stored file is empty")
                    } else {
                        ready(file)
                    }
                }.onFailure { e ->
                    EventLog.add("Attachment download failed: ${e.message}")
                    callbacks.onError("Could not download attachment: ${e.message}")
                }
            }
        }
    }

    /** Hands the cached file to an external viewer through a read-only FileProvider URI. */
    private fun openCached(activity: Activity, file: File, attachment: AttachmentMeta) {
        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.files", file)
        val mime = attachment.mime?.takeIf { it.isNotBlank() } ?: "application/octet-stream"
        EventLog.add("Opening attachment ${AttachmentCache.displayName(attachment)}")
        openUri(activity, uri, mime)
    }

    /**
     * Copies the bytes into the system Downloads collection. The file survives cache eviction and
     * is visible in the Files app; the viewer is best effort because the save already succeeded.
     */
    private fun saveCached(activity: Activity, file: File, attachment: AttachmentMeta) {
        val name = DownloadNames.forAttachment(attachment, file)
        val mime = attachment.mime?.takeIf { it.isNotBlank() } ?: "application/octet-stream"
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + DownloadNames.FOLDER)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val resolver = activity.contentResolver
        val uri = try {
            resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
        } catch (_: SecurityException) {
            null
        }
        if (uri == null) {
            callbacks.onError(activity.getString(R.string.attachment_download_unavailable))
            return
        }
        try {
            resolver.openOutputStream(uri)?.use { output ->
                file.inputStream().use { input -> input.copyTo(output) }
            } ?: throw IOException("no output stream")
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } catch (e: IOException) {
            resolver.delete(uri, null, null)
            callbacks.onError(activity.getString(R.string.attachment_download_failed, e.message.orEmpty()))
            return
        }
        Toast.makeText(
            activity,
            activity.getString(R.string.attachment_download_saved, name),
            Toast.LENGTH_LONG,
        ).show()
        EventLog.add("Saved attachment $name to Downloads/${DownloadNames.FOLDER}")
        // The save already succeeded; a missing viewer must not look like a failed download.
        openUri(activity, uri, mime, reportMissing = false)
    }

    private fun openUri(activity: Activity, uri: Uri, mime: String, reportMissing: Boolean = true) {
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            activity.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            if (reportMissing) callbacks.onError(activity.getString(R.string.attachment_no_viewer))
        }
    }

    companion object {
        private val MIME_TYPES = arrayOf(
            "image/*",
            "application/pdf",
            "text/*",
            "application/json",
        )
    }
}
