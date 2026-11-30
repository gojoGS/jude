package dev.jude.assistant.actions

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import dev.jude.assistant.backend.SpotifyApi
import dev.jude.contracts.ToolResult
import java.io.IOException
import java.net.SocketTimeoutException


/**
 * The one translation point from a thrown action exception to the [ActionResult] the tool returns.
 *
 * Handlers no longer catch platform failures themselves. [of] keeps the permission, missing-app,
 * network and argument copy specific; anything unexpected becomes one `failed:` result. A
 * programming error rethrows in debug so it surfaces in development instead of being hidden.
 */
object ActionFailure {

    private val contactsTools = setOf("search_contacts", "call_contact", "compose_sms")
    private val notificationTools = setOf("list_notifications", "dismiss_notification", "reply_notification")

    /** Maps [error] to the failure result for [tool]. Pass [debug] from BuildConfig at the caller. */
    fun of(error: Exception, tool: String, debug: Boolean): ActionResult {
        val message = when (error) {
            is SecurityException -> securityMessage(tool, error.message)
            is ActivityNotFoundException,
            is PackageManager.NameNotFoundException,
            -> missingAppMessage(tool)
            is SocketTimeoutException, is IOException -> networkMessage(tool, error)
            is IllegalArgumentException, is IllegalStateException -> invalidArgumentMessage(tool, error)
            is UnsupportedOperationException -> unsupportedMessage(tool, error)
            is SpotifyApi.ApiException -> spotifyMessage(tool, error)
            else -> {
                if (debug) throw error
                "failed: ${error.javaClass.simpleName}: ${error.message}"
            }
        }
        return ActionResult(false, message)
    }

    /** Runs an action and turns any thrown exception into a failure result. */
    @Suppress("TooGenericExceptionCaught") // The single funnel: every action exception becomes a result.
    fun wrap(tool: String, debug: Boolean, block: () -> ActionResult): ActionResult =
        try {
            block()
        } catch (e: Exception) {
            of(e, tool, debug)
        }

    /** Runs a callback-style entry point, delivering the mapped failure through [onFailure]. */
    @Suppress("TooGenericExceptionCaught") // The single funnel: every action exception becomes a result.
    fun guard(tool: String, debug: Boolean, onFailure: (ActionResult) -> Unit, block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            onFailure(of(e, tool, debug))
        }
    }

    /** Runs [block], keeping [payload] when it fails so the tool answer keeps its shape. */
    @Suppress("TooGenericExceptionCaught") // The single funnel: every action exception becomes a result.
    fun wrapWithPayload(
        tool: String,
        debug: Boolean,
        payload: ToolResult,
        block: () -> ActionResult,
    ): ActionResult = try {
        block()
    } catch (e: Exception) {
        of(e, tool, debug).copy(payload = payload)
    }

    /**
     * Starts the first intent the phone can handle. Returns null when one started, or the
     * [onNone] failure when none did. Other exceptions propagate to the action boundary.
     */
    fun startFirst(
        context: Context,
        intents: List<Intent>,
        onNone: () -> ActionResult,
    ): ActionResult? {
        for (intent in intents) {
            try {
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return null
            } catch (_: ActivityNotFoundException) {
                continue
            }
        }
        return onNone()
    }

    private fun securityMessage(tool: String, message: String?): String = when {
        tool in contactsTools ->
            "Android blocked the contacts lookup. Grant contacts access in Jude settings, Actions, Access."
        tool == "spotify_open" || tool == "spotify_search" ->
            "Android blocked opening Spotify: ${detail(message)}"
        tool == "media_status" || tool == "media_control" ->
            "Android blocked media access. Open Jude settings, Actions, Access, and turn on notification access for Jude."
        tool == "set_dnd" ->
            "Android blocked Do Not Disturb. Open Jude settings, Actions, Access, and grant DND access."
        tool == "read_sms" ->
            "Android blocked SMS access. Grant READ_SMS with Shizuku or adb, or turn on " +
                "notification access in Jude settings, Actions, Access."
        tool in notificationTools ->
            "Android blocked notification access. Open Jude settings, Actions, Access, and turn on notification access for Jude."
        tool == "control_torch" ->
            "Android blocked the flashlight. Grant camera access in Jude settings, Actions, Access."
        tool == "set_volume" -> "Android blocked the volume change: ${detail(message)}"
        else -> "Android blocked that action: ${detail(message)}"
    }

    private fun missingAppMessage(tool: String): String =
        if (tool == "spotify_open" || tool == "spotify_search") {
            "Spotify is not installed on this phone."
        } else {
            "No app on the phone can handle that action."
        }

    private fun networkMessage(tool: String, error: Exception): String =
        if (tool.startsWith("spotify_")) {
            "Could not reach Spotify: ${error.javaClass.simpleName}."
        } else {
            "Could not reach the network: ${detail(error.message)}"
        }

    private fun invalidArgumentMessage(tool: String, error: Exception): String =
        "Invalid arguments for $tool: ${detail(error.message)}"

    private fun unsupportedMessage(tool: String, error: Exception): String {
        val feature = featureName(tool)
        val detail = error.message?.trim().orEmpty()
        return if (detail.isEmpty()) {
            "This phone does not support $feature."
        } else {
            "This phone does not support $feature: $detail"
        }
    }

    private fun spotifyMessage(tool: String, error: SpotifyApi.ApiException): String =
        error.message?.takeIf { it.isNotBlank() }
            ?: when (tool) {
                "spotify_status" -> "Spotify status failed."
                "spotify_search" -> "Spotify search failed."
                "spotify_play" -> "Spotify playback failed."
                "spotify_open" -> "Could not open Spotify."
                else -> "Spotify control failed."
            }

    private fun featureName(tool: String): String = when (tool) {
        "set_timer" -> "timers"
        "set_alarm" -> "alarms"
        "control_torch" -> "the flashlight"
        "set_volume" -> "volume control"
        "open_app" -> "opening apps"
        "open_url" -> "opening links"
        "device_status" -> "device status"
        "list_reminders", "cancel_reminder" -> "reminders"
        "list_notifications", "dismiss_notification", "reply_notification" -> "notifications"
        "read_sms" -> "SMS"
        "media_status", "media_control" -> "media control"
        "set_dnd" -> "Do Not Disturb"
        "search_contacts", "call_contact" -> "contacts"
        "compose_sms" -> "SMS"
        "compose_email" -> "email"
        "open_maps" -> "maps"
        else -> if (tool.startsWith("spotify_")) "Spotify" else tool
    }

    private fun detail(message: String?): String =
        message?.trim()?.takeIf { it.isNotEmpty() } ?: "unknown error"
}
