package dev.jude.server

import dev.jude.contracts.AutomationHook
import dev.jude.contracts.AutomationHookArgs
import dev.jude.contracts.AutomationHookRequest
import dev.jude.contracts.AutomationHookResponse
import dev.jude.contracts.AutomationHookResult
import dev.jude.contracts.AutomationLimits
import dev.jude.contracts.DeviceResult
import dev.jude.contracts.ErrorBody
import dev.jude.contracts.OkBody
import dev.jude.contracts.ToolWire
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.response.respondTextWriter
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.coroutines.withTimeoutOrNull

private const val DEVICE_HEARTBEAT_MS = 20_000L
private const val HELLO_FRAME = """{"type":"hello","server":"jude-backend"}"""

/**
 * The phone bridge: its inbound stream, the answers to the calls sent over it, and the automation
 * hook route. Each stream belongs to the authenticated device, so one phone reconnecting never
 * disturbs another.
 */
internal fun Route.deviceRoutes(app: AppContext) {
    deviceStream(app)
    deviceResult(app)
    automationHooks(app)
}

// The phone's only inbound channel: it connects out, so no port is opened on the device. Written
// as a raw SSE stream; the plugin path buffered frames instead of flushing them.
private fun Route.deviceStream(app: AppContext) {
    get("/device/stream") {
        val deviceId = call.authenticatedDeviceId()
            ?: return@get call.respond(
                HttpStatusCode.Forbidden,
                ErrorBody("a paired device token is required"),
            )
        call.respondTextWriter(ContentType.Text.EventStream) {
            val connection = app.device.attach(deviceId)
            try {
                write("data: $HELLO_FRAME\n\n")
                flush()
                while (true) {
                    val received = withTimeoutOrNull(DEVICE_HEARTBEAT_MS) {
                        connection.frames.receiveCatching()
                    }
                    if (received == null) {
                        write(": ping\n\n")
                    } else {
                        val frame = received.getOrNull() ?: break
                        when (frame) {
                            is DeviceFrame.Payload -> write("data: ${frame.json}\n\n")
                            DeviceFrame.Ping -> write(": ping\n\n")
                        }
                    }
                    flush()
                }
            } catch (_: java.io.IOException) {
                // Phone dropped the socket; the finally block reports it.
            } finally {
                app.device.detach(deviceId, connection)
            }
        }
    }
}

// A result only answers a call that was sent to the same authenticated device.
private fun Route.deviceResult(app: AppContext) {
    post("/device/result") {
        val deviceId = call.authenticatedDeviceId()
            ?: return@post call.respond(
                HttpStatusCode.Forbidden,
                ErrorBody("a paired device token is required"),
            )
        val body = call.receive<DeviceResult>()
        if (app.device.complete(deviceId, body)) {
            call.respond(HttpStatusCode.OK, OkBody(ok = true))
        } else {
            call.respond(HttpStatusCode.NotFound, ErrorBody("unknown callId"))
        }
    }
}

// One automation fired by a host script. The phone is the source of truth for which ids exist and
// which are enabled, so the route asks it instead of keeping a registry that every save, pause,
// delete, and boot would have to keep fresh.
private fun Route.automationHooks(app: AppContext) {
    post("/automations/hooks") {
        val body = runCatching { call.receive<AutomationHookRequest>() }.getOrNull()
            ?: return@post call.respond(
                HttpStatusCode.BadRequest,
                ErrorBody("a JSON body with an automation id is required"),
            )
        if (body.id <= 0L) {
            return@post call.respond(
                HttpStatusCode.BadRequest,
                ErrorBody("id must be a positive automation id"),
            )
        }
        if (body.text.length > AutomationLimits.HOOK_TEXT_MAX) {
            return@post call.respond(
                HttpStatusCode.PayloadTooLarge,
                ErrorBody("text can be at most ${AutomationLimits.HOOK_TEXT_MAX} characters"),
            )
        }
        // A device token targets its own phone. The bootstrap token is used by host scripts, which
        // have no device identity: it may only target the sole connected phone, because forwarding
        // a hook to the wrong device would run the wrong row.
        val target = call.authenticatedDeviceId() ?: app.device.onlyConnectedDeviceId()
        if (target == null) {
            val message = if (app.device.connected) {
                "more than one phone is connected; use a device token"
            } else {
                "phone is not connected"
            }
            return@post call.respond(HttpStatusCode.Conflict, ErrorBody(message))
        }
        if (!app.device.isConnected(target)) {
            return@post call.respond(
                HttpStatusCode.Conflict,
                ErrorBody("phone is not connected"),
            )
        }
        val outcome = app.device.call(
            target,
            AutomationHook.TOOL,
            ToolWire.encodeArgs(AutomationHookArgs(id = body.id, text = body.text)),
        )
        val result = ToolWire.decodeResult(AutomationHook.TOOL, outcome.data)
            as? AutomationHookResult
        if (outcome.ok) {
            return@post call.respond(
                HttpStatusCode.Accepted,
                AutomationHookResponse(
                    automationId = body.id,
                    status = result?.status.orEmpty(),
                ),
            )
        }
        val rejection = result?.message.orEmpty()
        when (result?.code) {
            AutomationHook.UNKNOWN,
            AutomationHook.DISABLED,
            -> call.respond(
                HttpStatusCode.NotFound,
                ErrorBody(
                    rejection.ifBlank {
                        "no enabled webhook automation with id ${body.id}"
                    },
                ),
            )

            AutomationHook.TEXT_TOO_LONG -> call.respond(
                HttpStatusCode.PayloadTooLarge,
                ErrorBody(rejection.ifBlank { "webhook text is too long" }),
            )

            else -> {
                // The stream can drop between the health read and the answer.
                if (!app.device.isConnected(target)) {
                    call.respond(
                        HttpStatusCode.Conflict,
                        ErrorBody("phone is not connected"),
                    )
                } else {
                    call.respond(
                        HttpStatusCode.BadGateway,
                        ErrorBody(
                            outcome.message.ifBlank { "the phone rejected the request" },
                        ),
                    )
                }
            }
        }
    }
}
