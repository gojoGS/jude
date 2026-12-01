package dev.jude.assistant.devices

import android.content.Context
import android.os.Handler
import android.os.Looper
import dev.jude.assistant.actions.ActionCopy
import dev.jude.assistant.actions.ActionEvent
import dev.jude.assistant.actions.ActionEventSink
import dev.jude.assistant.actions.ActionEvents
import dev.jude.assistant.actions.ActionResult
import dev.jude.assistant.actions.ConfirmationGate
import dev.jude.assistant.actions.ConfirmationRequest
import dev.jude.assistant.actions.ToolPayloads
import dev.jude.assistant.automation.AutomationEngine
import dev.jude.assistant.automation.AutomationHook
import dev.jude.assistant.automation.AutomationHookRun
import dev.jude.assistant.backend.BackendConnection
import dev.jude.assistant.backend.BackendHttp
import dev.jude.assistant.diagnostics.EventLog
import dev.jude.contracts.AutomationHookArgs
import dev.jude.contracts.AutomationHookResult
import dev.jude.contracts.ConfirmationResult
import dev.jude.contracts.DeviceCallFrame
import dev.jude.contracts.DeviceResult
import dev.jude.contracts.JudeJson
import dev.jude.contracts.ToolField
import java.io.IOException
import java.util.concurrent.Executors
import kotlinx.serialization.json.JsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response


/**
 * Keeps `GET /device/stream` open while the conversation screen is visible, executes the calls the
 * backend pushes, and posts `POST /device/result` back.
 *
 * The backend's MCP tool handler awaits that result, so the agent only speaks after the phone has
 * answered (or the call timed out).
 *
 * Executed actions are published through [events]; the default is the process bus, which fans the
 * event out to every screen that registered a listener.
 */
class DeviceActionClient(
    context: Context,
    private val connection: BackendConnection?,
    private val events: ActionEventSink = ActionEvents,
    private val onConnectionChanged: (Boolean) -> Unit = {},
) {
    private val appContext = context.applicationContext
    private val baseUrl = connection?.url.orEmpty()
    private val token = connection?.token.orEmpty()
    private val actions = DeviceActions(appContext)
    private val main = Handler(Looper.getMainLooper())

    // Network-backed actions (Spotify) must not block the main thread. One worker also keeps
    // concurrent actions from interleaving their Spotify calls.
    @Volatile
    private var worker = Executors.newSingleThreadExecutor()

    private val client = BackendHttp.client(
        connection,
        connectTimeoutMs = 10_000,
        readTimeoutMs = 0,
        pingIntervalMs = 20_000,
    )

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
        if (worker.isShutdown) worker = Executors.newSingleThreadExecutor()
        running = true
        backoffMs = 1_000L
        connect()
    }

    fun stop() {
        running = false
        onConnectionChanged(false)
        main.removeCallbacks(reconnect)
        streamCall?.cancel()
        streamCall = null
        worker.shutdownNow()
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
                    onConnectionChanged(false)
                    EventLog.add("Device bridge offline: ${e.message}")
                    scheduleReconnect()
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use { r ->
                        if (!r.isSuccessful) {
                            onConnectionChanged(false)
                            EventLog.add("Device bridge HTTP ${r.code}")
                            scheduleReconnect()
                            return
                        }
                        val source = r.body?.source()
                        if (source == null) {
                            onConnectionChanged(false)
                            scheduleReconnect()
                            return
                        }
                        backoffMs = 1_000L
                        onConnectionChanged(true)
                        EventLog.add("Device bridge connected")
                        try {
                            while (running && !call.isCanceled()) {
                                val line = source.readUtf8Line() ?: break
                                val frame = line.takeIf { it.startsWith("data:") }
                                    ?.substring(5)?.trim()
                                    ?.takeIf { it.isNotEmpty() }
                                    ?.let { raw ->
                                        runCatching {
                                            JudeJson.decodeFromString(
                                                DeviceCallFrame.serializer(),
                                                raw,
                                            )
                                        }.getOrNull()
                                    }
                                if (frame != null) {
                                    when (frame.type) {
                                        DeviceCallFrame.CALL -> handleCall(frame)
                                        DeviceCallFrame.HELLO -> Unit
                                    }
                                }
                            }
                        } catch (e: IOException) {
                            if (running && !call.isCanceled()) {
                                EventLog.add("Device bridge read error: ${e.message}")
                            }
                        }
                    }
                    onConnectionChanged(false)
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

    private fun handleCall(call: DeviceCallFrame) {
        val callId = call.callId
        if (callId.isEmpty()) return
        val tool = call.tool
        val args = call.args

        main.post {
            when {
                // The confirmation tool is the confirmation; never ask about asking.
                tool == "request_confirmation" -> {
                    actions.requestConfirmation(args) { result ->
                        finishCall(callId, tool, result)
                    }
                }
                // The backend's webhook route, not a model tool: no settings switch, no chip.
                tool == AutomationHook.TOOL -> handleHook(callId, tool, args)
                call.confirm -> askThenExecute(callId, tool, args)
                else -> executeAndFinish(callId, tool, args)
            }
        }
    }

    /** Runs one inbound webhook on the action worker and answers the backend with the outcome. */
    private fun handleHook(callId: String, tool: String, args: JsonObject) {
        val hook = ToolPayloads.args(tool, args) as? AutomationHookArgs
        if (hook == null) {
            finishHook(
                callId,
                AutomationHookRun(
                    accepted = false,
                    code = AutomationHook.UNKNOWN,
                    status = "",
                    message = "The webhook call is missing its automation id.",
                ),
            )
            return
        }
        runCatching {
            worker.execute {
                val run = AutomationEngine(appContext).runWebhook(hook.id, hook.text)
                main.post { finishHook(callId, run) }
            }
        }.onFailure {
            finishHook(
                callId,
                AutomationHookRun(
                    accepted = false,
                    code = AutomationHook.UNKNOWN,
                    status = "",
                    message = "Action worker is not available: ${it.message}",
                ),
            )
        }
    }

    private fun finishHook(callId: String, run: AutomationHookRun) {
        val data = ToolPayloads.encodeResult(
            AutomationHookResult(
                accepted = run.accepted,
                code = run.code,
                status = run.status,
                message = run.message,
            ),
        )
        EventLog.addAction(appContext, AutomationHook.TOOL, run.accepted, run.message)
        postResult(callId, ActionResult(run.accepted, run.message), data)
    }

    /** A `confirm: true` tool shows Allow / Cancel before the executor sees it. */
    private fun askThenExecute(callId: String, tool: String, args: JsonObject) {
        val request = ActionCopy.confirmation(tool, args)
        val shown = ConfirmationGate.request(request) { allowed ->
            if (allowed) {
                executeAndFinish(callId, tool, args)
            } else {
                // The tool never runs, so its own result would only say "failed". Record the
                // decline as the permission event instead, with the same detail the sheet showed.
                events.emit(declinedEvent(request))
                finishCall(callId, tool, ActionResult(false, "cancelled by user"), publish = false)
            }
        }
        if (!shown) {
            finishCall(
                callId,
                tool,
                ActionResult(false, "Confirmation needs the Jude conversation screen open."),
            )
        }
    }

    private fun executeAndFinish(callId: String, tool: String, args: JsonObject) {
        runCatching {
            worker.execute {
                val result = actions.execute(tool, args)
                main.post { finishCall(callId, tool, result) }
            }
        }.onFailure {
            finishCall(callId, tool, ActionResult(false, "Action worker is not available: ${it.message}"))
        }
    }

    /** The Allow / Cancel sheet's "Cancel" is the permission result, not a failed tool. */
    private fun declinedEvent(request: ConfirmationRequest): ActionEvent {
        val result = ConfirmationResult(
            allowed = false,
            title = request.title,
            message = request.summary,
            kind = request.kind,
            fields = request.fields.map { ToolField(it.label, it.value) },
            note = request.note,
            allowLabel = request.allowLabel,
        )
        return ActionEvent(
            tool = "request_confirmation",
            ok = true,
            message = "The user declined \"${request.title}\".",
            data = ToolPayloads.encodeResult(result),
        )
    }

    private fun finishCall(
        callId: String,
        tool: String,
        result: ActionResult,
        publish: Boolean = true,
    ) {
        val data = result.payload?.let(ToolPayloads::encodeResult)
        EventLog.addAction(appContext, tool, result.ok, result.message)
        if (publish) events.emit(ActionEvent(tool, result.ok, result.message, data))
        postResult(callId, result, data)
    }

    private fun postResult(callId: String, result: ActionResult, data: JsonObject?) {
        if (!running) return
        val payload = DeviceResult(
            callId = callId,
            ok = result.ok,
            message = result.message,
            data = data,
        )
        val request = Request.Builder()
            .url("${baseUrl.trimEnd('/')}/device/result")
            .header("Authorization", "Bearer $token")
            .post(JudeJson.encodeToString(DeviceResult.serializer(), payload).toRequestBody(JSON))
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
