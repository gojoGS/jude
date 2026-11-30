package dev.jude.assistant.platform

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.net.toUri
import dev.jude.assistant.R
import dev.jude.assistant.capture.AttachmentLimits
import dev.jude.assistant.capture.CaptureFiles
import dev.jude.assistant.conversation.ConversationLaunch
import java.io.File
import java.io.IOException

/**
 * System share target. Copies the shared images into Jude's cache with the same 8 MB cap the
 * conversation uses, then opens [MainActivity] with the text and the first image staged.
 * Nothing is uploaded or sent until the person taps Send; the send path stays the existing
 * `readAttachment` -> `backend.uploadAttachment` -> `/chat` flow.
 */
class ShareActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            finish()
            return
        }

        val single = intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        val multiple = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
        val content = ShareTarget.read(
            action = intent.action,
            type = intent.type,
            text = intent.getStringExtra(Intent.EXTRA_TEXT),
            stream = single?.toString(),
            streams = multiple?.map { it.toString() },
        )
        if (content.isEmpty) {
            Toast.makeText(this, getString(R.string.share_nothing_to_share), Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        if (content.imageUris.isEmpty()) {
            openConversation(content.text, emptyList())
            return
        }

        val declaredType = intent.type
        Thread {
            val copied = mutableListOf<String>()
            val now = System.currentTimeMillis()
            for ((index, raw) in content.imageUris.withIndex()) {
                val file = runCatching { copyImage(raw.toUri(), now, index, declaredType) }.getOrNull()
                if (file != null) copied.add(file.path)
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (copied.isEmpty()) {
                    Toast.makeText(
                        this,
                        "Could not read the shared image. Jude did not attach anything.",
                        Toast.LENGTH_LONG,
                    ).show()
                    finish()
                    return@runOnUiThread
                }
                val skipped = content.imageUris.size - copied.size
                if (skipped > 0) {
                    Toast.makeText(
                        this,
                        "Skipped $skipped image${if (skipped == 1) "" else "s"} that could not be read or exceeded 8 MB.",
                        Toast.LENGTH_LONG,
                    ).show()
                }
                openConversation(content.text, copied)
            }
        }.start()
    }

    private fun openConversation(text: String, paths: List<String>) {
        startActivity(ConversationLaunch.intent(this, stagedText = text, stagedImages = paths))
        finish()
    }

    /**
     * Streams one shared image into the cache, stopping before the byte cap so a hostile or huge
     * provider cannot exhaust memory or disk. Returns null for empty, unreadable, or oversized data.
     */
    private fun copyImage(uri: Uri, now: Long, index: Int, declaredType: String?): File? {
        val resolved = contentResolver.getType(uri)
        val mime = resolved?.takeIf { it != "image/*" }
            ?: declaredType?.takeIf { ShareTarget.isImageMime(it) && it != "image/*" }
            ?: "image/jpeg"
        val target = CaptureFiles.newSharedFile(this, now, index, mime)
        runCatching {
            val input = contentResolver.openInputStream(uri) ?: return null
            input.use { stream ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val read = stream.read(buffer)
                        if (read < 0) break
                        total += read
                        if (AttachmentLimits.tooLarge(total)) {
                            throw IOException(AttachmentLimits.TOO_LARGE_MESSAGE)
                        }
                        output.write(buffer, 0, read)
                    }
                }
            }
        }.onFailure {
            target.delete()
            return null
        }
        if (!AttachmentLimits.withinCap(target.length())) {
            target.delete()
            return null
        }
        return target
    }
}
