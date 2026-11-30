package dev.jude.assistant.capture

import android.content.Intent


/**
 * The handoff from a capture or a share into [ConversationLaunch]: draft text in the composer,
 * image paths attached, never sent. The intent extras are one-shot, so rotation and later plain
 * launches cannot stage the same content twice.
 */
object CaptureStaging {

    const val EXTRA_TEXT = "dev.jude.assistant.extra.STAGED_TEXT"
    const val EXTRA_IMAGES = "dev.jude.assistant.extra.STAGED_IMAGES"

    data class Staged(
        val text: String,
        val imagePaths: List<String>,
    ) {
        val isEmpty: Boolean get() = text.isEmpty() && imagePaths.isEmpty()
    }

    fun read(text: String?, imagePaths: List<String>?): Staged = Staged(
        text = text?.trim().orEmpty().take(4_000),
        imagePaths = imagePaths.orEmpty()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(AttachmentLimits.MAX_SHARE_IMAGES),
    )

    /**
     * Shared or captured text joins what the user already typed instead of replacing it. Mirrors
     * the dictation merge so a half-written message is never lost.
     */
    fun combineText(existing: String, staged: String): String {
        if (staged.isEmpty()) return existing
        if (existing.isBlank()) return staged
        return if (existing.last().isWhitespace()) existing + staged else "$existing $staged"
    }

    fun applyTo(intent: Intent, staged: Staged) {
        if (staged.text.isNotEmpty()) intent.putExtra(EXTRA_TEXT, staged.text)
        if (staged.imagePaths.isNotEmpty()) {
            intent.putStringArrayListExtra(EXTRA_IMAGES, ArrayList(staged.imagePaths))
        }
    }

    /**
     * Reads and removes the extras. Removing them is what makes the handoff one-shot: a rotation
     * after the conversation opened must not re-attach the image.
     */
    fun consume(intent: Intent): Staged {
        val staged = read(
            text = intent.getStringExtra(EXTRA_TEXT),
            imagePaths = intent.getStringArrayListExtra(EXTRA_IMAGES),
        )
        intent.removeExtra(EXTRA_TEXT)
        intent.removeExtra(EXTRA_IMAGES)
        return staged
    }
}
