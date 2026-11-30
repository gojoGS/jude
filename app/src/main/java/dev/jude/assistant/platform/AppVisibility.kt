package dev.jude.assistant.platform


/**
 * Whether a Jude activity is visible right now. Background activity launches are blocked by
 * Android, so UI intents (open app, open URL) check this and fail with a clear message instead of
 * being silently dropped.
 */
object AppVisibility {
    @Volatile
    var visible: Boolean = false

    /** Conversation on screen while [visible]; the outbox uses it to decide about a notification. */
    @Volatile
    var conversationId: String? = null
}
