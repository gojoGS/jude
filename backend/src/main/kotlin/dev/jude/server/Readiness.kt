package dev.jude.server

import dev.jude.contracts.Health
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Subsystem state for readiness reporting. Liveness is the process answering at all; readiness is
 * whether a chat turn can be served right now. Device state is read from the channel itself, so it
 * cannot disagree with the live connection.
 */
class Readiness {
    val opencode = AtomicBoolean(false)
    val events = AtomicBoolean(false)
    val tools = AtomicBoolean(false)

    fun ready(): Boolean = opencode.get() && events.get() && tools.get()

    fun snapshot(
        version: String,
        conversations: Int,
        feedbackConfigured: Boolean,
        phone: Boolean,
        pendingCalls: Int,
        workspace: Boolean,
    ): Health = Health(
        ok = true,
        version = version,
        opencode = opencode.get(),
        tools = tools.get(),
        events = events.get(),
        phone = phone,
        feedback = feedbackConfigured,
        pendingCalls = pendingCalls,
        conversations = conversations,
        workspace = workspace,
    )
}
