package dev.jude.assistant.ui.conversation

import androidx.compose.runtime.Immutable

/**
 * One-shot launch parameters for the conversation screen.
 *
 * The host builds this from its Intent so the screen never reads one. [conversationId] selects a
 * thread; null keeps the active one. [stagedText] and [stagedImages] come from a camera, share, or
 * screenshot hand-off and are merged into the composer without being sent. [voiceEntry] starts a
 * voice turn on arrival, and [devTests] opens the developer panel once. Keyguard dismissal and
 * lock-screen window flags stay a host concern: only an Activity can request them.
 */
@Immutable
data class ConversationEntry(
    val voiceEntry: Boolean = false,
    val stagedText: String? = null,
    val stagedImages: List<String> = emptyList(),
    val devTests: Boolean = false,
    val conversationId: String? = null,
)
