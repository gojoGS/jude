package dev.jude.assistant

import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Hands out short-lived Soniox keys.
 *
 * With a configured backend the key is minted per stream (single-use, ~60 s), so the phone never
 * holds the long-lived key. Without a backend (debug builds only) the static developer key from
 * `local.properties` is used.
 */
class TokenProvider(
    private val backendUrl: String,
    private val backendToken: String,
) {

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    val usesBackend: Boolean get() = backendUrl.isNotBlank() && backendToken.isNotBlank()

    fun fetch(usage: String, callback: (Result<String>) -> Unit) {
        if (!usesBackend) {
            callback(Result.failure(IllegalStateException("Backend not configured in this build")))
            return
        }
        val body = JSONObject()
            .put("usageType", usage)
            .put("clientRef", "android")
            .toString()
            .toRequestBody(JSON)
        val request = Request.Builder()
            .url("${backendUrl.trimEnd('/')}/soniox/key")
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
                        callback(Result.failure(IOException("key request HTTP ${r.code}: ${text.take(160)}")))
                        return
                    }
                    val key = runCatching { JSONObject(text).optString("apiKey") }.getOrNull()
                    if (key.isNullOrBlank()) {
                        callback(Result.failure(IOException("key response had no apiKey")))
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
