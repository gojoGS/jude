package dev.jude.assistant.conversation


/** Conversation lifecycle, shared by the screen and the orb so the two cannot drift. */
enum class AssistantState {
    IDLE,

    /** Mic is hot and the VAD is waiting for speech: no network work has started yet. */
    ARMED,
    CONNECTING,
    LISTENING,
    PAUSED,
    SENDING,
    THINKING,
    SPEAKING,
    ERROR,
}
