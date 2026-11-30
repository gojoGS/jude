package dev.jude.assistant.session

import androidx.compose.runtime.Immutable
import dev.jude.assistant.conversation.AssistantState
import dev.jude.assistant.conversation.AttachmentMeta
import dev.jude.assistant.conversation.TurnUsage

/**
 * Everything a conversation screen draws that belongs to the process rather than the screen.
 *
 * The process-scoped [AssistantSession] is the only writer; a screen collects this flow and
 * renders it. Live-only values (partial, streaming text, busy label) are kept here too, so a
 * screen that attaches mid-turn sees exactly what the previous one saw.
 */
@Immutable
data class AssistantUiState(
    val conversationId: String,
    val assistantState: AssistantState,
    val partial: String,
    val busyLabel: String,
    val textMode: Boolean,
    val dictationActive: Boolean,
    val dictationFinishing: Boolean,
    val attachment: AttachmentMeta?,
    val backendReachable: Boolean?,
    val offlineBlocked: Boolean,
    val error: UiError?,
    val notice: String?,
    val streamingText: String,
    /** Regenerate target counted from the end of the transcript; null for a fresh reply. */
    val streamingTargetOrdinal: Int?,
    val replyUsage: TurnUsage?,
)

/** The error copy currently shown, plus whether it is the offline block a probe can clear. */
@Immutable
data class UiError(val message: String, val offline: Boolean)
