package dev.jude.assistant

import android.app.PendingIntent
import android.content.Context
import android.content.Intent


/**
 * The one explicit voice-entry contract shared by the Quick Settings tile, the home-screen widget
 * and the launcher shortcut. Every entry lands in [ConversationActivity] with this action, so the
 * conversation screen runs the same [ConversationActivity.beginVoiceEntry] path as the system
 * assistant gesture instead of a second listening setup.
 */
object VoiceEntry {

    /**
     * Custom action because a static shortcut's extras are always strings: a boolean extra would
     * silently read as false and open the screen without starting the mic.
     */
    const val ACTION_TALK = "dev.jude.assistant.action.TALK"

    /** Distinct request codes so two entry points never share one PendingIntent identity. */
    const val REQUEST_CODE_TILE = 41_001
    const val REQUEST_CODE_WIDGET = 41_002

    /** True when the explicit action or the assistant gesture's one-shot extra asks for a turn. */
    fun isVoiceEntry(action: String?, voiceEntryExtra: Boolean): Boolean =
        action == ACTION_TALK || voiceEntryExtra

    /** A fresh intent per launch, so no extras leak between entry points. */
    fun intent(context: Context): Intent =
        Intent(context, ConversationActivity::class.java)
            .setAction(ACTION_TALK)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun pendingIntent(context: Context, requestCode: Int): PendingIntent =
        PendingIntent.getActivity(
            context,
            requestCode,
            intent(context),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
}
