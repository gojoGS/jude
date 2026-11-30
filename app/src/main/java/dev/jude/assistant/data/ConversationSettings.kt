package dev.jude.assistant.data

/**
 * The settings the conversation screen reads, kept to a narrow seam.
 *
 * The ViewModel depends on this instead of [SettingsRepository]: a JVM test supplies a value
 * without Robolectric, and the screen cannot reach the write APIs.
 */
fun interface ConversationSettings {

    /** Off keeps push-to-talk: the user taps the orb to send. */
    fun autoSend(): Boolean

    companion object {
        /** Used by tests that do not exercise auto-send. */
        val Off: ConversationSettings = ConversationSettings { false }
    }
}
