package dev.jude.assistant.backend

import android.content.Context
import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * The slice of the Spotify Web API Jude needs. Everything here is synchronous and runs on the
 * device-action worker thread; callers turn [ApiException] into a clean action result.
 *
 * Reads are used for verification, not assumption: play/pause/skip read the player back after the
 * command so the agent can only report what Spotify actually says.
 */
object SpotifyApi {

    data class Hit(
        val type: String,
        val name: String,
        val artist: String,
        val album: String,
        val uri: String,
        val id: String,
    )

    data class Playback(
        val deviceName: String,
        val deviceId: String,
        val deviceType: String,
        val deviceVolume: Int,
        val playing: Boolean,
        val track: String,
        val artist: String,
        val album: String,
        val uri: String,
        val contextUri: String,
    )

    /** A Spotify request failure with wording that can be spoken to the user as-is. */
    class ApiException(message: String, cause: Throwable? = null) : Exception(message, cause)

    private const val BASE = "https://api.spotify.com"

    private val JSON = "application/json".toMediaType()

    private val client = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .callTimeout(8, TimeUnit.SECONDS)
        .build()

    private data class HttpResponse(val code: Int, val body: String)

    // ------------------------------------------------------------------ player

    /** Current player state, or null when Spotify reports no active device (HTTP 204). */
    @Throws(ApiException::class)
    fun playback(context: Context): Playback? {
        val response = request(context, "GET", "$BASE/v1/me/player", null)
        if (response.code == 204 || response.body.isBlank()) return null
        val json = runCatching { JSONObject(response.body) }.getOrNull()
            ?: throw ApiException("Spotify returned an unreadable player state.")
        return parsePlayback(json)
    }

    /** Waits briefly for Spotify to reflect an asynchronous player command. */
    fun awaitPlayback(
        context: Context,
        attempts: Int,
        accept: (Playback?) -> Boolean,
    ): Playback? {
        var last: Playback? = null
        for (attempt in 0 until attempts.coerceAtLeast(1)) {
            last = playback(context)
            if (accept(last)) return last
            if (attempt < attempts - 1) {
                try {
                    Thread.sleep(350)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
            }
        }
        return last
    }

    // ------------------------------------------------------------------ search

    @Throws(ApiException::class)
    fun search(context: Context, query: String, type: String, limit: Int): List<Hit> {
        val json = searchRaw(context, query, type, limit)
        val items = json.optJSONObject("${type}s")?.optJSONArray("items") ?: JSONArray()
        val hits = ArrayList<Hit>(items.length())
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            hits.add(parseHit(type, item))
        }
        return hits
    }

    /**
     * Explicit entity resolution for playback: prefer the top track, then album, then artist.
     * Returns null when nothing matches instead of guessing.
     */
    @Throws(ApiException::class)
    fun searchTop(context: Context, query: String): Hit? {
        val url = "$BASE/v1/search".toHttpUrl().newBuilder()
            .addQueryParameter("q", query)
            .addQueryParameter("type", "track,album,artist")
            .addQueryParameter("limit", "1")
            .build()
            .toString()
        val response = request(context, "GET", url, null)
        val json = runCatching { JSONObject(response.body) }.getOrNull()
            ?: throw ApiException("Spotify returned unreadable search results.")
        for (type in listOf("track", "album", "artist")) {
            val first = json.optJSONObject("${type}s")?.optJSONArray("items")?.optJSONObject(0)
            if (first != null) return parseHit(type, first)
        }
        return null
    }

    @Throws(ApiException::class)
    private fun searchRaw(context: Context, query: String, type: String, limit: Int): JSONObject {
        val url = "$BASE/v1/search".toHttpUrl().newBuilder()
            .addQueryParameter("q", query)
            .addQueryParameter("type", type)
            .addQueryParameter("limit", limit.toString())
            .build()
            .toString()
        val response = request(context, "GET", url, null)
        return runCatching { JSONObject(response.body) }.getOrNull()
            ?: throw ApiException("Spotify returned unreadable search results.")
    }

    // ---------------------------------------------------------------- playback

    /** Starts a track (`uris`) or an album/artist/playlist (`context_uri`). */
    @Throws(ApiException::class)
    fun play(context: Context, uri: String, isContext: Boolean) {
        val body = if (isContext) {
            JSONObject().put("context_uri", uri)
        } else {
            JSONObject().put("uris", JSONArray().put(uri))
        }
        request(context, "PUT", "$BASE/v1/me/player/play", body)
    }

    @Throws(ApiException::class)
    fun pause(context: Context) {
        request(context, "PUT", "$BASE/v1/me/player/pause", JSONObject())
    }

    @Throws(ApiException::class)
    fun next(context: Context) {
        request(context, "POST", "$BASE/v1/me/player/next", null)
    }

    @Throws(ApiException::class)
    fun previous(context: Context) {
        request(context, "POST", "$BASE/v1/me/player/previous", null)
    }

    // ------------------------------------------------------------------ parsing

    private fun parsePlayback(json: JSONObject): Playback {
        val device = json.optJSONObject("device")
        val item = json.optJSONObject("item")
        val artists = item?.optJSONArray("artists")
        val artist = if (artists != null) {
            (0 until artists.length())
                .mapNotNull { artists.optJSONObject(it)?.optString("name")?.takeIf(String::isNotBlank) }
                .joinToString(", ")
        } else {
            item?.optJSONObject("show")?.optString("name").orEmpty()
        }
        val album = item?.optJSONObject("album")?.optString("name").orEmpty()
        return Playback(
            deviceName = device?.optString("name").orEmpty(),
            deviceId = device?.optString("id").orEmpty(),
            deviceType = device?.optString("type").orEmpty(),
            deviceVolume = device?.optInt("volume_percent", -1) ?: -1,
            playing = json.optBoolean("is_playing", false),
            track = item?.optString("name").orEmpty(),
            artist = artist,
            album = album,
            uri = item?.optString("uri").orEmpty(),
            contextUri = json.optJSONObject("context")?.optString("uri").orEmpty(),
        )
    }

    private fun parseHit(type: String, item: JSONObject): Hit {
        val artists = item.optJSONArray("artists")
        val artist = when (type) {
            "playlist" -> item.optJSONObject("owner")?.optString("display_name").orEmpty()
            "artist", "album" -> joinArtists(artists ?: item.optJSONArray("artists"))
            else -> joinArtists(artists)
        }
        return Hit(
            type = type,
            name = item.optString("name").trim(),
            artist = artist,
            album = item.optJSONObject("album")?.optString("name").orEmpty(),
            uri = item.optString("uri").trim(),
            id = item.optString("id").trim(),
            )
    }

    private fun joinArtists(artists: JSONArray?): String {
        if (artists == null) return ""
        return (0 until artists.length())
            .mapNotNull { artists.optJSONObject(it)?.optString("name")?.takeIf(String::isNotBlank) }
            .joinToString(", ")
    }

    // -------------------------------------------------------------------- http

    @Throws(ApiException::class)
    private fun request(
        context: Context,
        method: String,
        url: String,
        body: JSONObject?,
    ): HttpResponse {
        var token = requestToken(context, force = false)
        var response = send(method, url, body, token)
        if (response.code == 401) {
            token = requestToken(context, force = true)
            response = send(method, url, body, token)
            if (response.code == 401) {
                SpotifyAuth.clearSession(context)
                throw ApiException("Spotify sign-in expired. Open Settings, Integrations, and tap Connect Spotify.")
            }
        }
        if (response.code !in 200..299 && response.code != 204) {
            throw ApiException(errorMessage(response))
        }
        return response
    }

    /** Fetches a token for the request, translating the auth error into this API's exception. */
    private fun requestToken(context: Context, force: Boolean): String = try {
        if (force) SpotifyAuth.forceRefresh(context) else SpotifyAuth.accessToken(context)
    } catch (e: SpotifyAuthException) {
        throw ApiException(e.message ?: SpotifyAuth.NOT_CONNECTED_MESSAGE, e)
    }

    private fun send(
        method: String,
        url: String,
        body: JSONObject?,
        token: String,
    ): HttpResponse = try {
        val builder = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
        when (method) {
            "GET" -> builder.get()
            "PUT" -> builder.put((body ?: JSONObject()).toString().toRequestBody(JSON))
            "POST" -> builder.post("".toRequestBody(null))
            else -> builder.get()
        }
        client.newCall(builder.build()).execute().use { response ->
            HttpResponse(response.code, response.body?.string().orEmpty())
        }
    } catch (failure: IOException) {
        throw ApiException("Could not reach Spotify: ${failure.javaClass.simpleName}.", failure)
    }

    private fun errorMessage(response: HttpResponse): String {
        val json = runCatching { JSONObject(response.body) }.getOrNull()
        val error = json?.optJSONObject("error")
        val reason = error?.optString("reason").orEmpty()
        val message = error?.optString("message").orEmpty()
        return when {
            reason == "NO_ACTIVE_DEVICE" ->
                "Spotify has no active device. Open Spotify on the phone and start a song once, then try again."
            reason == "PREMIUM_REQUIRED" || message.contains("premium", ignoreCase = true) ->
                "Spotify playback control needs Spotify Premium."
            response.code == 404 && message.isNotBlank() ->
                "Spotify could not play that: ${message.take(140)}"
            response.code == 429 ->
                "Spotify is rate limiting requests. Try again in a moment."
            message.isNotBlank() -> "Spotify error: ${message.take(140)}"
            else -> "Spotify request failed with HTTP ${response.code}."
        }
    }
}
