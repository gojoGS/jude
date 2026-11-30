package dev.jude.assistant.actions

import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import dev.jude.assistant.platform.CapabilityState
import dev.jude.contracts.MediaControlArgs
import dev.jude.contracts.MediaControlResult
import dev.jude.contracts.MediaControls
import dev.jude.contracts.MediaStatusResult
import java.util.Locale


/** Reads and controls the media session the notification listener can see. */
class MediaActions(context: Context) {

    private val context = context.applicationContext

    fun mediaStatus(): ActionResult {
        if (!CapabilityState.notificationAccess(context)) {
            return ActionResult(false, CapabilityState.NOTIFICATION_ACCESS_HINT)
        }
        val sessions = activeMediaSessions()
            ?: return ActionResult(false, CapabilityState.NOTIFICATION_ACCESS_HINT)
        if (sessions.isEmpty()) {
            return ActionResult(
                true,
                "Nothing is playing.",
                MediaStatusResult(playing = false, controls = null),
            )
        }
        // Prefer the session that is actually playing; a paused session is still worth reporting.
        val controller = sessions.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: sessions.first()
        val label = AppLabel.of(context, controller.packageName)
        val metadata = controller.metadata
        val title = metadata?.description?.title?.toString()?.trim().orEmpty()
        val artist = metadata?.description?.subtitle?.toString()?.trim()
            ?: metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST)?.trim().orEmpty()
        val album = metadata?.getString(MediaMetadata.METADATA_KEY_ALBUM)?.trim().orEmpty()
        val playing = controller.playbackState?.state == PlaybackState.STATE_PLAYING
        val what = listOfNotNull(
            label.takeIf { it.isNotBlank() },
            title.takeIf { it.isNotBlank() },
            artist.takeIf { it.isNotBlank() },
        ).joinToString(" · ")
        val message = if (playing) "Playing $what." else "$what is paused."
        return ActionResult(
            true,
            message,
            MediaStatusResult(
                packageName = controller.packageName,
                app = label,
                title = title,
                artist = artist,
                album = album,
                playing = playing,
                controls = mediaControls(controller),
            ),
        )
    }

    fun mediaControl(args: MediaControlArgs): ActionResult {
        val action = args.action.lowercase(Locale.US)
        val required = requiredAction(action)
            ?: return ActionResult(false, "Media action must be play, pause, next, previous, or stop.")
        if (!CapabilityState.notificationAccess(context)) {
            return ActionResult(false, CapabilityState.NOTIFICATION_ACCESS_HINT)
        }
        val sessions = activeMediaSessions()
            ?: return ActionResult(false, CapabilityState.NOTIFICATION_ACCESS_HINT)
        if (sessions.isEmpty()) {
            return ActionResult(false, "Nothing is playing, so there is no media session to control.")
        }
        val controller = sessions.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: sessions.first()
        val label = AppLabel.of(context, controller.packageName)
        val available = controller.playbackState?.actions ?: 0L
        if (available and required == 0L) {
            return ActionResult(false, "$label does not offer that control right now.")
        }
        perform(action, controller)
        val playing = controller.playbackState?.state == PlaybackState.STATE_PLAYING
        return ActionResult(
            true,
            completionMessage(action, label),
            MediaControlResult(
                action = action,
                packageName = controller.packageName,
                app = label,
                playing = playing,
            ),
        )
    }

    private fun requiredAction(action: String): Long? = when (action) {
        "play" -> PlaybackState.ACTION_PLAY
        "pause" -> PlaybackState.ACTION_PAUSE
        "next" -> PlaybackState.ACTION_SKIP_TO_NEXT
        "previous" -> PlaybackState.ACTION_SKIP_TO_PREVIOUS
        "stop" -> PlaybackState.ACTION_STOP
        else -> null
    }

    private fun perform(action: String, controller: MediaController) {
        val controls = controller.transportControls
        when (action) {
            "play" -> controls.play()
            "pause" -> controls.pause()
            "next" -> controls.skipToNext()
            "previous" -> controls.skipToPrevious()
            "stop" -> controls.stop()
        }
    }

    private fun completionMessage(action: String, label: String): String = when (action) {
        "play" -> "Playing $label."
        "pause" -> "Paused $label."
        "next" -> "Skipped to the next track."
        "previous" -> "Went back to the previous track."
        else -> "Stopped $label."
    }

    private fun activeMediaSessions(): List<MediaController>? {
        val manager = context.getSystemService(MediaSessionManager::class.java) ?: return null
        return try {
            manager.getActiveSessions(CapabilityState.listenerComponent(context))
        } catch (e: Exception) {
            null
        }
    }

    private fun mediaControls(controller: MediaController): MediaControls {
        val actions = controller.playbackState?.actions ?: 0L
        return MediaControls(
            play = actions and PlaybackState.ACTION_PLAY != 0L,
            pause = actions and PlaybackState.ACTION_PAUSE != 0L,
            next = actions and PlaybackState.ACTION_SKIP_TO_NEXT != 0L,
            previous = actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS != 0L,
            stop = actions and PlaybackState.ACTION_STOP != 0L,
        )
    }
}
