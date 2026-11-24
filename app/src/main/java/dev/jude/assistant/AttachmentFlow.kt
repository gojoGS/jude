package dev.jude.assistant

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Owns the pending attachment: the picker, the worker-thread read with its size limit, and the
 * cached copy opened through FileProvider.
 *
 * Bytes are Base64 encoded once and kept in memory only, so the phone never persists a copy and
 * the backend can build a `data:` URL. [pending] changes only through [choose]/[clear], and the
 * screen is told to redraw through [Callbacks].
 */
internal class AttachmentFlow(
    private val activity: AppCompatActivity,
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

    private val pick = activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) load(uri)
    }

    fun choose() {
        try {
            pick.launch(arrayOf("image/*", "application/pdf", "text/*", "application/json"))
        } catch (e: Exception) {
            callbacks.onError("No file picker available")
        }
    }

    fun clear() {
        pending = null
        callbacks.onPendingChanged()
    }

    /**
     * Reads the chosen document on a worker thread. The bytes are Base64 encoded once and kept in
     * memory only, so the phone never persists a copy and the backend can build a `data:` URL.
     */
    private fun load(uri: Uri) {
        Thread {
            val result = runCatching { read(uri) }
            activity.runOnUiThread {
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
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
        var name = "attachment"
        activity.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (index >= 0) {
                        cursor.getString(index)?.takeIf { it.isNotBlank() }?.let { name = it }
                    }
                }
            }
        val mime = activity.contentResolver.getType(uri) ?: "application/octet-stream"
        val input = activity.contentResolver.openInputStream(uri)
            ?: throw IllegalArgumentException("Could not open attachment")
        val bytes = input.use { stream ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            var total = 0
            while (true) {
                val read = stream.read(buffer)
                if (read < 0) break
                total += read
                if (total > MAX_ATTACHMENT_BYTES) {
                    throw IllegalArgumentException("Attachment is too large (max 8 MB)")
                }
                out.write(buffer, 0, read)
            }
            out.toByteArray()
        }
        if (bytes.isEmpty()) throw IllegalArgumentException("The selected file is empty")
        return ChatAttachment(
            name = name.take(120),
            mime = mime,
            size = bytes.size.toLong(),
            base64 = Base64.encodeToString(bytes, Base64.NO_WRAP),
        )
    }

    /**
     * Opens the cached copy when one exists; otherwise downloads it once, then opens it. The bytes
     * are the only thing this screen ever writes to disk, under an id the backend already owns.
     */
    fun open(attachment: AttachmentMeta) {
        val cached = AttachmentCache.existing(activity, attachment)
        if (cached != null) {
            openCached(cached, attachment)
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
            activity.runOnUiThread {
                downloading.remove(id)
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                result.onSuccess {
                    val file = AttachmentCache.existing(activity, attachment)
                    if (file == null) {
                        callbacks.onError("Could not download attachment: the stored file is empty")
                    } else {
                        openCached(file, attachment)
                    }
                }.onFailure { e ->
                    EventLog.add("Attachment download failed: ${e.message}")
                    callbacks.onError("Could not download attachment: ${e.message}")
                }
            }
        }
    }

    /** Hands the cached file to an external viewer through a read-only FileProvider URI. */
    private fun openCached(file: File, attachment: AttachmentMeta) {
        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.files", file)
        val mime = attachment.mime?.takeIf { it.isNotBlank() } ?: "application/octet-stream"
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        EventLog.add("Opening attachment ${AttachmentCache.displayName(attachment)}")
        try {
            activity.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            callbacks.onError("No app can open this file")
        }
    }

    companion object {
        private const val MAX_ATTACHMENT_BYTES = 8 * 1024 * 1024
    }
}
