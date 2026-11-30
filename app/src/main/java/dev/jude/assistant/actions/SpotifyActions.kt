package dev.jude.assistant.actions

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import dev.jude.assistant.BuildConfig
import dev.jude.assistant.backend.SpotifyApi
import dev.jude.assistant.backend.SpotifyAuth
import dev.jude.contracts.SpotifyDevice
import dev.jude.contracts.SpotifyHit
import dev.jude.contracts.SpotifyOpenArgs
import dev.jude.contracts.SpotifyOpenResult
import dev.jude.contracts.SpotifyPlayArgs
import dev.jude.contracts.SpotifyPlaybackResult
import dev.jude.contracts.SpotifySearchArgs
import dev.jude.contracts.SpotifySearchResult
import dev.jude.contracts.SpotifyStatusResult
import dev.jude.contracts.ToolResult
import java.util.Locale

/**
 * Spotify tools. Playback goes through the Web API and is verified against the reported state;
 * search and opening the app fall back to the installed app when the account is not connected.
 */
class SpotifyActions(context: Context) {

    private val context = context.applicationContext

    fun spotifyStatus(): ActionResult {
        var data = SpotifyStatusResult(
            configured = SpotifyAuth.configured(),
            authenticated = SpotifyAuth.isConnected(context),
            activeDevice = null,
        )
        if (!SpotifyAuth.configured()) {
            return ActionResult(
                true,
                "${SpotifyAuth.NOT_CONFIGURED_MESSAGE} Spotify search can still open the app.",
                data,
            )
        }
        if (!SpotifyAuth.isConnected(context)) {
            return ActionResult(true, SpotifyAuth.NOT_CONNECTED_MESSAGE, data)
        }
        return ActionFailure.wrapWithPayload("spotify_status", BuildConfig.DEBUG, data) {
            val playback = SpotifyApi.playback(context)
            if (playback == null) {
                ActionResult(
                    true,
                    "Spotify is connected, but no device is active. Open Spotify on the phone once, then try again.",
                    data,
                )
            } else {
                data = data.copy(
                    playing = playback.playing,
                    track = playback.track,
                    artist = playback.artist,
                    album = playback.album,
                    uri = playback.uri,
                    activeDevice = if (
                        playback.deviceName.isNotBlank() || playback.deviceType.isNotBlank()
                    ) {
                        SpotifyDevice(
                            id = playback.deviceId,
                            name = playback.deviceName,
                            type = playback.deviceType,
                            volumePercent = playback.deviceVolume,
                        )
                    } else {
                        null
                    },
                )
                ActionResult(true, describePlayback(playback), data)
            }
        }
    }

    fun spotifySearch(args: SpotifySearchArgs): ActionResult {
        val query = args.query.trim()
        if (query.isEmpty() || query.length > 200) {
            return ActionResult(false, "Spotify search needs 1 to 200 characters.")
        }
        val type = args.type?.trim()?.lowercase(Locale.US)?.ifEmpty { "track" } ?: "track"
        if (type !in setOf("track", "album", "artist", "playlist")) {
            return ActionResult(false, "Spotify search type must be track, album, artist, or playlist.")
        }
        val limit = args.limit ?: 5
        if (limit !in 1..10) {
            return ActionResult(false, "Spotify search limit must be between 1 and 10.")
        }
        if (!SpotifyAuth.configured() || !SpotifyAuth.isConnected(context)) {
            return openSpotifySearch(
                query,
                note = if (!SpotifyAuth.configured()) {
                    "Spotify is not configured, so pick a result in the app."
                } else {
                    "Spotify is not connected, so pick a result in the app."
                },
            )
        }
        val hits = SpotifyApi.search(context, query, type, limit)
        val noun = if (hits.size == 1) type else "${type}s"
        return ActionResult(
            true,
            if (hits.isEmpty()) {
                "No Spotify $noun found for \"$query\"."
            } else {
                "Found ${hits.size} Spotify $noun for \"$query\"."
            },
            SpotifySearchResult(
                configured = true,
                authenticated = true,
                query = query,
                type = type,
                count = hits.size,
                results = hits.map { hitJson(it) },
            ),
        )
    }

    fun spotifyPlay(args: SpotifyPlayArgs): ActionResult {
        spotifyReady()?.let { return it }
        val query = args.query.trim()
        val requestedUri = args.uri.trim()
        if (query.isEmpty() && requestedUri.isEmpty()) {
            return ActionResult(false, "A Spotify search query or a Spotify URI is required.")
        }
        if (query.length > 200) {
            return ActionResult(false, "Spotify search needs 1 to 200 characters.")
        }
        if (requestedUri.length > 300 || (requestedUri.isNotEmpty() && !requestedUri.startsWith("spotify:"))) {
            return ActionResult(false, "That does not look like a Spotify URI.")
        }
        val uri: String
        val type: String
        val expectedName: String
        if (requestedUri.isNotEmpty()) {
            uri = requestedUri
            type = uri.removePrefix("spotify:").substringBefore(":").ifEmpty { "track" }
            expectedName = ""
        } else {
            val hit = SpotifyApi.searchTop(context, query)
                ?: return ActionResult(
                    false,
                    "No Spotify track, album, or artist matches \"$query\".",
                )
            uri = hit.uri
            type = hit.type
            expectedName = hit.name
        }
        val isContext = type != "track" && type != "episode"
        SpotifyApi.play(context, uri, isContext)
        val playback = SpotifyApi.awaitPlayback(context, attempts = 3) { state ->
            state != null && state.playing &&
                (
                    state.uri == uri ||
                        state.contextUri == uri ||
                        (!isContext && expectedName.isNotBlank() &&
                            state.track.equals(expectedName, ignoreCase = true))
                    )
        }
        val verified = playback != null && playback.playing &&
            (
                playback.uri == uri ||
                    playback.contextUri == uri ||
                    (!isContext && expectedName.isNotBlank() &&
                        playback.track.equals(expectedName, ignoreCase = true))
                )
        val data = playbackData(playback).copy(
            requestedUri = uri,
            requestedType = type,
            verified = verified,
        )
        return when {
            verified -> ActionResult(true, describePlayback(playback!!), data)
            playback == null -> ActionResult(
                false,
                "Spotify accepted the play command, but no active device reports playback.",
                data,
            )
            playback.playing -> ActionResult(
                false,
                "Spotify is playing \"${playback.track}\" instead of the requested item.",
                data,
            )
            else -> ActionResult(
                false,
                "Spotify accepted the play command, but reports \"${playback.track}\" as paused.",
                data,
            )
        }
    }

    fun spotifyTransport(action: String): ActionResult {
        spotifyReady()?.let { return it }
        val current = if (action == "pause" || action == "next" || action == "previous") {
            SpotifyApi.playback(context)
        } else {
            null
        }
        if (action == "pause" && current != null && !current.playing) {
            return ActionResult(
                true,
                if (current.track.isBlank()) "Spotify is already paused." else "Spotify is already paused on \"${current.track}\".",
                playbackData(current).copy(action = action, verified = true),
            )
        }
        if ((action == "next" || action == "previous") && current?.contextUri.isNullOrBlank()) {
            return ActionResult(
                false,
                "Spotify is playing a single track. Open an album or playlist to ${if (action == "next") "skip" else "go back"}.",
            )
        }
        val before = if (action == "pause") null else current
        when (action) {
            "pause" -> SpotifyApi.pause(context)
            "next" -> SpotifyApi.next(context)
            "previous" -> SpotifyApi.previous(context)
            else -> return ActionResult(false, "Unknown Spotify transport action.")
        }
        val after = SpotifyApi.awaitPlayback(context, attempts = 3) { state ->
            when (action) {
                "pause" -> state != null && !state.playing
                else -> state != null && (before == null || state.uri != before.uri)
            }
        }
        val data = playbackData(after).copy(action = action)
        return when (action) {
            "pause" -> when {
                after == null -> ActionResult(
                    false,
                    "Spotify accepted pause, but no active device reports its state.",
                    data.copy(verified = false),
                )
                !after.playing -> ActionResult(
                    true,
                    if (after.track.isBlank()) "Paused Spotify." else "Paused \"${after.track}\".",
                    data.copy(verified = true),
                )
                else -> ActionResult(
                    false,
                    "Spotify still reports \"${after.track}\" as playing.",
                    data.copy(verified = false),
                )
            }
            else -> {
                val verified = after != null && (before == null || after.uri != before.uri)
                val verb = if (action == "next") "Skipped" else "Went back"
                when {
                    after == null -> ActionResult(
                        false,
                        "Spotify accepted the $action command, but no active device reports its state.",
                        data.copy(verified = false),
                    )
                    verified -> ActionResult(
                        true,
                        if (after.track.isBlank()) {
                            "Spotify $verb."
                        } else {
                            "$verb to \"${after.track}\"${byArtist(after)}."
                        },
                        data.copy(verified = true),
                    )
                    else -> ActionResult(
                        false,
                        "Spotify accepted the $action command, but still reports \"${after.track}\".",
                        data.copy(verified = false),
                    )
                }
            }
        }
    }

    fun spotifyOpen(args: SpotifyOpenArgs): ActionResult {
        val query = args.query.trim()
        if (query.isEmpty()) return openSpotifyApp()
        if (query.length > 200) {
            return ActionResult(false, "A Spotify search needs 1 to 200 characters.")
        }
        return openSpotifySearch(query, note = "")
    }

    /** Playback tools never fall back to the app: they either work or say exactly what is missing. */
    private fun spotifyReady(): ActionResult? = when {
        !SpotifyAuth.configured() -> ActionResult(false, SpotifyAuth.NOT_CONFIGURED_MESSAGE)
        !SpotifyAuth.isConnected(context) -> ActionResult(false, SpotifyAuth.NOT_CONNECTED_MESSAGE)
        else -> null
    }

    private fun openSpotifyApp(): ActionResult {
        val intent = context.packageManager.getLaunchIntentForPackage(SPOTIFY_PACKAGE)
            ?: Intent(Intent.ACTION_VIEW, "spotify:".toUri()).setPackage(SPOTIFY_PACKAGE)
        return startSpotifyIntent(
            intent,
            "Opened Spotify.",
            SpotifyOpenResult(opened = true, packageName = SPOTIFY_PACKAGE),
        )
    }

    private fun openSpotifySearch(query: String, note: String): ActionResult {
        val uri = ("spotify:search:" + Uri.encode(query)).toUri()
        val intent = Intent(Intent.ACTION_VIEW, uri).setPackage(SPOTIFY_PACKAGE)
        val message = "Opened Spotify search for \"$query\"." + if (note.isBlank()) "" else " $note"
        return startSpotifyIntent(
            intent,
            message,
            SpotifySearchResult(
                configured = SpotifyAuth.configured(),
                authenticated = SpotifyAuth.isConnected(context),
                query = query,
                opened = true,
            ),
        )
    }

    private fun startSpotifyIntent(
        intent: Intent,
        successMessage: String,
        payload: ToolResult,
    ): ActionResult = ActionLaunch.open(
        context,
        listOf(intent),
        successMessage,
        { payload },
        { ActionResult(false, "Spotify is not installed on this phone.", payload.opened(false)) },
    )

    private fun ToolResult.opened(value: Boolean): ToolResult = when (this) {
        is SpotifyOpenResult -> copy(opened = value)
        is SpotifySearchResult -> copy(opened = value)
        else -> this
    }

    private fun playbackData(playback: SpotifyApi.Playback?): SpotifyPlaybackResult =
        SpotifyPlaybackResult(
            playing = playback?.playing ?: false,
            track = playback?.track.orEmpty(),
            artist = playback?.artist.orEmpty(),
            album = playback?.album.orEmpty(),
            uri = playback?.uri.orEmpty(),
            activeDevice = if (
                playback != null &&
                (playback.deviceName.isNotBlank() || playback.deviceType.isNotBlank())
            ) {
                SpotifyDevice(
                    id = playback.deviceId,
                    name = playback.deviceName,
                    type = playback.deviceType,
                    volumePercent = playback.deviceVolume,
                )
            } else {
                null
            },
        )

    private fun describePlayback(playback: SpotifyApi.Playback): String {
        val on = if (playback.deviceName.isBlank()) "" else " on ${playback.deviceName}"
        val title = when {
            playback.track.isNotBlank() -> "\"${playback.track}\"${byArtist(playback)}"
            playback.album.isNotBlank() -> "\"${playback.album}\""
            else -> "Spotify"
        }
        return if (playback.playing) {
            "Playing $title$on."
        } else {
            "Spotify is connected. $title is paused$on."
        }
    }

    private fun byArtist(playback: SpotifyApi.Playback): String =
        if (playback.artist.isBlank()) "" else " by ${playback.artist}"

    private fun hitJson(hit: SpotifyApi.Hit): SpotifyHit = SpotifyHit(
        type = hit.type,
        name = hit.name,
        artist = hit.artist,
        album = hit.album,
        uri = hit.uri,
        id = hit.id,
    )

    companion object {
        private const val SPOTIFY_PACKAGE = "com.spotify.music"
    }
}
