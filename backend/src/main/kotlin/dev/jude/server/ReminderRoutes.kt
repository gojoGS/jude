package dev.jude.server

import dev.jude.contracts.ErrorBody
import dev.jude.contracts.RemindersUpdate
import io.ktor.http.HttpStatusCode
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.put

/** The phone's durable reminder mirror; both the paired phone and the bootstrap token may call it. */
fun Route.reminderRoutes(mirror: ReminderMirror) {
    get("/reminders") {
        call.respond(HttpStatusCode.OK, mirror.snapshot())
    }

    put("/reminders") {
        val body = call.receive<RemindersUpdate>()
        try {
            call.respond(HttpStatusCode.OK, mirror.replace(body))
        } catch (invalid: IllegalArgumentException) {
            call.respond(HttpStatusCode.BadRequest, ErrorBody(invalid.message ?: "invalid reminders"))
        }
    }
}
