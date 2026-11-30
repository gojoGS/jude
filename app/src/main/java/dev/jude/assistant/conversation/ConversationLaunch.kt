package dev.jude.assistant.conversation

import android.content.Context
import android.content.Intent
import dev.jude.assistant.capture.CaptureStaging
import dev.jude.assistant.platform.MainActivity


/**
 * The one launch contract for the assistant surface.
 *
 * Every notification, widget, tile, session, service, and in-app link builds its intent here so
 * the destination and its one-shot extras are defined once. The extras keep the strings the
 * legacy conversation activity used, and staged content goes through [CaptureStaging] so a
 * camera, screenshot, or share hand-off is still merged into the composer and never sent.
 */
object ConversationLaunch {

    const val EXTRA_CONVERSATION_ID = "conversation_id"
    const val EXTRA_VOICE_ENTRY = "voice_entry"
    const val EXTRA_DEV_TESTS = "dev_tests"

    /** A fresh intent; callers that need a PendingIntent add their own action or request code. */
    fun intent(
        context: Context,
        conversationId: String? = null,
        voiceEntry: Boolean = false,
        devTests: Boolean = false,
        stagedText: String? = null,
        stagedImages: List<String> = emptyList(),
    ): Intent = Intent(context, MainActivity::class.java)
        .addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP,
        )
        .apply {
            conversationId?.takeIf { it.isNotBlank() }?.let { putExtra(EXTRA_CONVERSATION_ID, it) }
            if (voiceEntry) putExtra(EXTRA_VOICE_ENTRY, true)
            if (devTests) putExtra(EXTRA_DEV_TESTS, true)
            CaptureStaging.applyTo(this, CaptureStaging.read(stagedText, stagedImages))
        }

    fun start(
        context: Context,
        conversationId: String? = null,
        voiceEntry: Boolean = false,
        devTests: Boolean = false,
        stagedText: String? = null,
        stagedImages: List<String> = emptyList(),
    ) {
        context.startActivity(
            intent(
                context = context,
                conversationId = conversationId,
                voiceEntry = voiceEntry,
                devTests = devTests,
                stagedText = stagedText,
                stagedImages = stagedImages,
            ),
        )
    }
}
