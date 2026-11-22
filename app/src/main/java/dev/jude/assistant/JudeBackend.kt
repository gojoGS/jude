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
 * Thin client for the Jude backend (`server/jude-backend.mjs`).
 *
 * `/chat` streams Server-Sent Events: `start`, then `delta` text fragments, then one terminal
 * event (`done`, `cancelled`, `error`). Reading happens on an OkHttp thread; callers must post to
 * the UI thread themselves.
 */
class JudeBackend(private val baseUrl: String, private val token: String) {

    interface Listener {
        fun onStart()

        fun onDelta(delta: String)

        fun onDone(text: String)

        fun onCancelled(text: String)

        fun onError(message: String)
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var chatCall: Call? = null

    val isConfigured: Boolean get() = baseUrl.isNotBlank() && token.isNotBlank()

    fun chat(conversationId: String, text: String, listener: Listener) {
        if (!isConfigured) {
            listener.onError("Backend not configured in this build")
            return
        }
        val payload = JSONObject()
            .put("conversationId", conversationId)
            .put("text", text)
            .toString()
            .toRequestBody(JSON)
        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/chat")
            .header("Authorization", "Bearer $token")
            .post(payload)
            .build()

        chatCall = client.newCall(request).also { call ->
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (call.isCanceled()) return
                    EventLog.add("Backend chat failure: ${e.javaClass.simpleName}: ${e.message}")
                    listener.onError(e.message ?: "network error")
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { r -> consumeStream(call, r, listener) }
                }
            })
        }
    }

    private fun consumeStream(call: Call, response: Response, listener: Listener) {
        if (!response.isSuccessful) {
            val body = runCatching { response.body?.string().orEmpty() }.getOrDefault("")
            listener.onError("backend HTTP ${response.code}: ${body.take(160)}")
            return
        }
        val source = response.body?.source() ?: run {
            listener.onError("empty backend response")
            return
        }
        val full = StringBuilder()
        var sawTerminal = false
        try {
            while (!call.isCanceled()) {
                val line = source.readUtf8Line() ?: break
                if (!line.startsWith("data:")) continue
                val raw = line.substring(5).trim()
                if (raw.isEmpty()) continue
                val json = runCatching { JSONObject(raw) }.getOrNull() ?: continue
                when (json.optString("type")) {
                    "start" -> listener.onStart()
                    "delta" -> {
                        val delta = json.optString("text")
                        if (delta.isNotEmpty()) {
                            full.append(delta)
                            listener.onDelta(delta)
                        }
                    }
                    "done" -> {
                        sawTerminal = true
                        listener.onDone(json.optString("text").ifEmpty { full.toString() })
                        return
                    }
                    "cancelled" -> {
                        sawTerminal = true
                        listener.onCancelled(json.optString("text").ifEmpty { full.toString() })
                        return
                    }
                    "error" -> {
                        sawTerminal = true
                        listener.onError(json.optString("message").ifEmpty { "backend error" })
                        return
                    }
                }
            }
        } catch (e: IOException) {
            if (!call.isCanceled()) {
                EventLog.add("Backend stream error: ${e.message}")
                listener.onError(e.message ?: "stream error")
            }
            return
        }
        if (!sawTerminal && !call.isCanceled()) {
            listener.onDone(full.toString())
        }
    }

    fun cancel(conversationId: String) {
        chatCall?.cancel()
        chatCall = null
        if (!isConfigured) return
        val payload = JSONObject().put("conversationId", conversationId).toString().toRequestBody(JSON)
        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/chat/cancel")
            .header("Authorization", "Bearer $token")
            .post(payload)
            .build()
        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                EventLog.add("Backend cancel failure: ${e.message}")
            }

            override fun onResponse(call: Call, response: Response) {
                response.close()
            }
        })
    }

    fun resetConversation(conversationId: String) {
        if (!isConfigured) return
        val payload = JSONObject().put("conversationId", conversationId).toString().toRequestBody(JSON)
        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/conversation/reset")
            .header("Authorization", "Bearer $token")
            .post(payload)
            .build()
        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                EventLog.add("Backend reset failure: ${e.message}")
            }

            override fun onResponse(call: Call, response: Response) {
                response.close()
            }
        })
    }

    companion object {
        private val JSON = "application/json".toMediaType()
    }
}
