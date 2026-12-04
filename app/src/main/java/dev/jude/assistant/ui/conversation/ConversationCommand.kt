package dev.jude.assistant.ui.conversation

/**
 * Every screen command the ViewModel owns. Host-only actions live in the route adapter.
 *
 * One sealed type rather than a wide actions interface, so the route can translate a tap into one
 * value and the dispatcher can stay a single exhaustive `when`.
 */
internal sealed interface ConversationCommand {

    data class Send(val text: String) : ConversationCommand

    data object Stop : ConversationCommand

    data object CancelTurn : ConversationCommand

    data object PauseResume : ConversationCommand

    data object ToggleTextMode : ConversationCommand

    data class SetMode(val text: Boolean) : ConversationCommand

    data object StartListening : ConversationCommand

    data object StopListening : ConversationCommand

    data object StartDictation : ConversationCommand

    data object StopDictation : ConversationCommand

    data object ClearAttachment : ConversationCommand

    data object TakePhoto : ConversationCommand

    data class Regenerate(val messageId: Long) : ConversationCommand

    data object NewConversation : ConversationCommand

    data class RetryQueued(val requestId: String) : ConversationCommand

    data class CancelQueued(val requestId: String) : ConversationCommand

    data class Confirm(val allowed: Boolean) : ConversationCommand

    data object DismissConfirmation : ConversationCommand

    data class SetComposer(val text: String) : ConversationCommand

    data class ToggleChip(val messageId: Long) : ConversationCommand

    data class ToggleAttachment(val messageId: Long) : ConversationCommand

    data object EditAsText : ConversationCommand

    data object OrbTap : ConversationCommand

    data object ClearScreen : ConversationCommand

    data object DismissDevPanel : ConversationCommand

    data class DevSpeak(val text: String, val language: String) : ConversationCommand

    data class DevLoopback(val phrase: String, val language: String) : ConversationCommand
}

/** Plain share payload; the route turns it into an ACTION_SEND chooser. */
internal data class SharePayload(val title: String, val text: String)
