package dev.jude.assistant.ui.car

import dev.jude.assistant.conversation.AssistantState

/** The only five words car mode ever puts on screen. */
internal enum class CarPhase {
    IDLE,
    LISTENING,
    THINKING,
    SPEAKING,
    ERROR,
}

/** What the single big primary target does in the current phase. */
internal enum class CarAction {
    TALK,
    STOP,
}

/** Everything car mode draws, derived from the session state and nothing else. */
internal data class CarModeUi(
    val phase: CarPhase,
    val action: CarAction,
)

/**
 * Folds the conversation lifecycle into car mode's vocabulary.
 *
 * The mapping is exhaustive so a new [AssistantState] cannot silently fall through to idle while
 * a turn is live. A paused capture still belongs to a listening turn, and a typed/voice turn that
 * has not produced a reply yet reads as "thinking".
 */
internal fun carModeUi(state: AssistantState): CarModeUi = when (state) {
    AssistantState.IDLE -> CarModeUi(CarPhase.IDLE, CarAction.TALK)
    AssistantState.ARMED,
    AssistantState.CONNECTING,
    AssistantState.LISTENING,
    AssistantState.PAUSED -> CarModeUi(CarPhase.LISTENING, CarAction.STOP)

    AssistantState.SENDING,
    AssistantState.THINKING -> CarModeUi(CarPhase.THINKING, CarAction.STOP)

    AssistantState.SPEAKING -> CarModeUi(CarPhase.SPEAKING, CarAction.TALK)
    AssistantState.ERROR -> CarModeUi(CarPhase.ERROR, CarAction.TALK)
}
