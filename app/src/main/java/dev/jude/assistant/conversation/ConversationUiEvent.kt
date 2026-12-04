package dev.jude.assistant.conversation

import dev.jude.assistant.actions.ActionChip
import dev.jude.contracts.Card


/** One thing a conversation screen must draw; every event is safe to receive at any time. */
internal sealed interface ConversationUiEvent {

    /** Cached `/health` answer, or null before the first probe of this screen. */
    data class Reachable(val reachable: Boolean?) : ConversationUiEvent

    data class StateChanged(val state: AssistantState) : ConversationUiEvent

    data class ModeChanged(val text: Boolean, val animate: Boolean) : ConversationUiEvent

    /** Label under the busy dots: Sending, Thinking, Transcribing, or a tool status. */
    data class Busy(val label: String) : ConversationUiEvent

    data class Partial(val text: String) : ConversationUiEvent

    /** A one-off hint override, such as "nothing heard", that outlives the state change. */
    data class Notice(val text: String) : ConversationUiEvent

    /** A notice persisted as a transcript chip, such as "Session reset". */
    data class TranscriptNotice(val text: String, val ok: Boolean = true) : ConversationUiEvent

    /** A transcript chip with its own tap target, such as a recalled conversation. */
    data class TranscriptChip(val chip: ActionChip) : ConversationUiEvent

    /** A structured card for the reply in flight; attached above its streaming text. */
    data class TranscriptCardEvent(val card: Card) : ConversationUiEvent

    data class Failed(val message: String, val offline: Boolean) : ConversationUiEvent

    data object ReplyStarted : ConversationUiEvent

    /** Rewrite the bubble with this id instead of opening a new one (regenerate). */
    data class RegenerateStarted(val messageId: Long) : ConversationUiEvent

    data class ReplyDelta(val text: String) : ConversationUiEvent

    data class ReplyFinished(
        val text: String,
        val usage: TurnUsage? = null,
    ) : ConversationUiEvent

    data class ReplySettled(
        val text: String,
        val usage: TurnUsage? = null,
    ) : ConversationUiEvent

    data class UserTurn(
        val text: String,
        val attachment: AttachmentMeta?,
        val requestId: String? = null,
    ) : ConversationUiEvent

    /** Delivery state of a queued user turn changed (waiting, failed, or cancelled). */
    data class PendingChanged(
        val requestId: String,
        val delivery: MessageDelivery?,
        val error: String? = null,
    ) : ConversationUiEvent

    data class AttachmentUploaded(val attachment: AttachmentMeta) : ConversationUiEvent

    data object PendingAttachmentChanged : ConversationUiEvent

    /** One on-demand screen read is attached to the next turn; [appLabel] names its source app. */
    data class ScreenAttached(val appLabel: String) : ConversationUiEvent

    /** The attached screen text was used, dismissed, or dropped with its turn. */
    data object ScreenCleared : ConversationUiEvent

    data class Level(val level: Float) : ConversationUiEvent

    data class DictationUi(val active: Boolean) : ConversationUiEvent

    data class DictationPartial(val merged: String) : ConversationUiEvent

    data class DictationFinished(val merged: String?) : ConversationUiEvent

    data object DictationFinishing : ConversationUiEvent
}

/** True while the turn owns a socket, a capture, or the mic: none of that survives the process. */
internal fun AssistantState.isLive(): Boolean = when (this) {
    AssistantState.ARMED,
    AssistantState.CONNECTING,
    AssistantState.LISTENING,
    AssistantState.PAUSED,
    AssistantState.SENDING,
    AssistantState.THINKING,
    AssistantState.SPEAKING,
    -> true
    AssistantState.IDLE, AssistantState.ERROR -> false
}
