package dev.jude.assistant.ui.car

import dev.jude.assistant.session.AssistantSession
import dev.jude.assistant.session.AssistantUiState
import kotlinx.coroutines.flow.StateFlow

/**
 * The slice of the process-scoped session car mode needs, so the ViewModel can be driven by a fake
 * in a JVM test. The production adapter forwards every call verbatim; car mode never owns a turn.
 */
internal interface CarModeSession {

    val state: StateFlow<AssistantUiState>

    fun startListening()

    fun stopListening()

    fun stopEverything()

    fun stopSpeech()

    fun onCapturePause()

    fun blockForOffline()

    fun probe(onResult: (Boolean) -> Unit)

    fun onProbeResult(reachable: Boolean)
}

/** Forwards car mode to the same singleton the conversation screen observes. */
internal class AssistantCarModeSession(
    private val session: AssistantSession,
) : CarModeSession {

    override val state: StateFlow<AssistantUiState> get() = session.state

    override fun startListening() = session.startListening()

    override fun stopListening() = session.stopListening()

    override fun stopEverything() = session.stopEverything()

    override fun stopSpeech() = session.stopSpeech()

    override fun onCapturePause() = session.onCapturePause()

    override fun blockForOffline() = session.blockForOffline()

    override fun probe(onResult: (Boolean) -> Unit) = session.probe(onResult)

    override fun onProbeResult(reachable: Boolean) = session.onProbeResult(reachable)
}
