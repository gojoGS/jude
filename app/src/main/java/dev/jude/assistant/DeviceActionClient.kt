package dev.jude.assistant

import android.content.Context
import android.os.Handler
import android.os.Looper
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
 * Keeps `GET /device/stream` open while the conversation screen is visible, executes the calls the
 * backend pushes, and posts `POST /device/result` back.
 *
 * The backend's MCP tool handler awaits that result, so the agent only speaks after the phone has
 * answered (or the call timed out).
 */
class DeviceActionClient(
    context: Context,
    private val baseUrl: String,
    private val token: String,
) {
    private val actions = DeviceActions(context)
    private val main = Handler(Looper.getMainLooper())

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var running = false

    @Volatile
    private var streamCall: Call? = null

    private var backoffMs = 1_000L

    private val reconnect = Runnable {
        if (running) connect()
    }

    fun start() {
        if (running || baseUrl.isBlank() || token.isBlank()) return
        running = true
        backoffMs = 1_000L
        connect()
    }

    fun stop() {
        running = false
        main.removeCallbacks(reconnect)
        streamCall?.cancel()
        streamCall = null
    }

    private fun connect() {
        if (!running) return
        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/device/stream")
            .header("Authorization", "Bearer $token")
            .header("Accept", "text/event-stream")
            .get()
            .build()

        streamCall = client.newCall(request).also { call ->
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (!running || call.isCanceled()) return
                    EventLog.add("Device bridge offline: ${e.message}")
                    scheduleReconnect()
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { r ->
                        if (!r.isSuccessful) {
                            EventLog.add("Device bridge HTTP ${r.code}")
                            scheduleReconnect()
                            return
                        }
                        val source = r.body?.source()
                        if (source == null) {
                            scheduleReconnect()
                            return
                        }
                        backoffMs = 1_000L
                        EventLog.add("Device bridge connected")
                        try {
                            while (running && !call.isCanceled()) {
                                val line = source.readUtf8Line() ?: break
                                if (!line.startsWith("data:")) continue
                                val raw = line.substring(5).trim()
                                if (raw.isEmpty()) continue
                                val event = runCatching { JSONObject(raw) }.getOrNull() ?: continue
                                when (event.optString("type")) {
                                    "call" -> handleCall(event)
                                    "hello" -> Unit
                                }
                            }
                        } catch (e: IOException) {
                            if (running && !call.isCanceled()) {
                                EventLog.add("Device bridge read error: ${e.message}")
                            }
                        }
                    }
                    if (running) scheduleReconnect()
                }
            })
        }
    }

    private fun scheduleReconnect() {
        if (!running) return
        main.removeCallbacks(reconnect)
        main.postDelayed(reconnect, backoffMs)
        backoffMs = (backoffMs * 2).coerceAtMost(30_000L)
    }

    private fun handleCall(event: JSONObject) {
        val callId = event.optString("callId")
        val tool = event.optString("tool")
        val args = event.optJSONObject("args") ?: JSONObject()
        if (callId.isEmpty()) return

        main.post {
            val result = try {
                actions.execute(tool, args)
            } catch (e: Throwable) {
                ActionResult(false, "Action crashed: ${e.javaClass.simpleName}: ${e.message}")
            }
            EventLog.add("Action $tool: ${if (result.ok) "ok" else "failed"} - ${result.message}")
            postResult(callId, result)
        }
    }

    private fun postResult(callId: String, result: ActionResult) {
        if (!running) return
        val payload = JSONObject()
            .put("callId", callId)
            .put("ok", result.ok)
            .put("message", result.message)
        if (result.data != null) payload.put("data", result.data)
        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/device/result")
            .header("Authorization", "Bearer $token")
            .post(payload.toString().toRequestBody(JSON))
            .build()
        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                EventLog.add("Action result post failed: ${e.message}")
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
