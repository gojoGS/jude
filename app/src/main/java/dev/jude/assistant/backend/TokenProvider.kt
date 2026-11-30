package dev.jude.assistant.backend

import dev.jude.assistant.diagnostics.EventLog
import java.io.IOException
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject

/**
 * A key request that reached the backend but was rejected (HTTP error or a malformed body).
 * Transport failures stay plain [IOException] so the UI can tell "laptop offline" from
 * "backend answered with an error".
 */
class KeyRequestException(message: String) : IOException(message)

/**
 * Hands out short-lived Soniox keys.
 *
 * With a configured backend the key is minted per stream (single-use, ~60 s), so the phone never
 * holds the long-lived key. Without a backend the fetch fails; speech needs a configured endpoint.
 */
class TokenProvider(
    private val connection: BackendConnection?,
) {

    private val backendUrl = connection?.url.orEmpty()
    private val backendToken = connection?.token.orEmpty()

    /**
     * Key fetches are on the speech path, so they fail fast: the backend is on the LAN/Tailscale
     * and a mint takes a few hundred milliseconds. A slow Soniox mint still gets the read timeout.
     */
    private val client = BackendHttp.client(
        connection,
        connectTimeoutMs = 2_500,
        readTimeoutMs = 8_000,
        callTimeoutMs = 10_000,
    )

    val usesBackend: Boolean
        get() = !connection?.url.isNullOrBlank() && !connection?.token.isNullOrBlank()

    fun fetch(usage: String, callback: (Result<String>) -> Unit) {
        if (!usesBackend) {
            callback(
                Result.failure(
                    KeyRequestException("Not paired. Open Settings → Connection and pair with your laptop."),
                ),
            )
            return
        }
        val url = BackendHttp.endpoint(connection!!, "/soniox/key")
        val body = JSONObject()
            .put("usageType", usage)
            .put("clientRef", "android")
            .toString()
            .toRequestBody(JSON)
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $backendToken")
            .post(body)
            .build()
        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                EventLog.add("TokenProvider failure: ${e.message}")
                callback(Result.failure(e))
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { r ->
                    val text = r.body?.string().orEmpty()
                    if (!r.isSuccessful) {
                        callback(Result.failure(KeyRequestException("HTTP ${r.code}: ${text.take(160)}")))
                        return
                    }
                    val key = runCatching { JSONObject(text).optString("apiKey") }.getOrNull()
                    if (key.isNullOrBlank()) {
                        callback(Result.failure(KeyRequestException("key response had no apiKey")))
                    } else {
                        callback(Result.success(key))
                    }
                }
            }
        })
    }

    companion object {
        private val JSON = "application/json".toMediaType()
    }
}
