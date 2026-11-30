package dev.jude.assistant.ui.car

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.jude.assistant.session.AssistantSession
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * Drives the car screen from the process-scoped [AssistantSession].
 *
 * Leaving the screen restores the spoken-replies preference it borrowed and releases the mic. The
 * turn itself keeps running in the session, exactly as it does when the conversation screen pauses.
 */
@HiltViewModel
internal class CarModeViewModel internal constructor(
    private val session: CarModeSession,
    private val settings: CarModeSettings,
) : ViewModel() {

    @Inject
    constructor(session: AssistantSession, settings: CarModeSettings) :
        this(AssistantCarModeSession(session), settings)

    val state: StateFlow<CarModeUi> = session.state
        .map { carModeUi(it.assistantState) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = carModeUi(session.state.value.assistantState),
        )

    /** Entering car mode forces spoken replies on; [onScreenPaused] puts the choice back. */
    fun onScreenResumed() = settings.enter()

    fun onScreenPaused() {
        settings.leave()
        session.onCapturePause()
    }

    /** The one big target: start a turn, or stop the one already running. */
    fun onPrimary() {
        val current = state.value
        when {
            current.action == CarAction.TALK -> startTalk()
            current.phase == CarPhase.THINKING -> session.stopEverything()
            else -> session.stopListening()
        }
    }

    /** Mirrors the orb's offline block: ask the session to probe instead of opening a dead turn. */
    fun startTalk() {
        if (session.state.value.backendReachable == false) {
            session.blockForOffline()
            session.probe { reachable -> session.onProbeResult(reachable) }
            return
        }
        session.startListening()
    }

    /** The Silence target: cancel whatever the assistant is saying right now. */
    fun onSilence() = session.stopSpeech()
}
