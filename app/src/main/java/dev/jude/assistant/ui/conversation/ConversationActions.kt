package dev.jude.assistant.ui.conversation

import androidx.compose.runtime.Stable
import dev.jude.assistant.conversation.AttachmentMeta

/** Composer commands: sending, the draft text, the pending attachment, and dictation. */
@Stable
interface ConversationInputActions {

    /** Sends the given text, trimmed; the composer is cleared only when the turn starts. */
    fun send(text: String)

    fun setComposer(text: String)

    /** Opens the system file picker through the screen's attachment flow. */
    fun chooseAttachment()

    /** Opens the system camera; the photo is staged in the composer, never sent. */
    fun takePhoto()

    fun clearAttachment()

    fun openAttachment(attachment: AttachmentMeta)

    /** Saves a file the agent produced into public Downloads/Jude, then opens it when possible. */
    fun saveAttachment(attachment: AttachmentMeta)

    fun startDictation()

    fun stopDictation()
}

/** Turn commands: capture, speech, mode switches, and the orb. */
@Stable
interface ConversationTurnActions {

    /** Interrupts the whole turn: capture, speech, and the reply. */
    fun stop()

    /** Cancels a voice turn before it became a message. */
    fun cancelTurn()

    /** Pauses a live voice turn, or resumes a paused one. */
    fun pauseResume()

    /** Swaps orb and composer; false while the conversation is too busy to switch. */
    fun toggleTextMode(): Boolean

    fun setMode(text: Boolean)

    fun startListening()

    fun stopListening()

    /** Drops a live voice transcript into the composer and switches to text mode. */
    fun editAsText()

    /** The orb's state-dependent action. */
    fun orbTap()

    /** Starts a fresh conversation, keeping the current thread's draft behind. */
    fun newConversation()
}

/** Transcript commands: rows, badges, cards, and queued deliveries. */
@Stable
interface ConversationTranscriptActions {

    /** Long-press on an assistant bubble: resend its user turn into the same bubble. */
    fun regenerate(messageId: Long)

    /** Opens an earlier conversation linked from a recall chip. */
    fun openConversation(id: String)

    fun retryQueued(requestId: String)

    fun cancelQueued(requestId: String)

    /** Cancels the phone-owned timer a card names. */
    fun cancelTimer(id: Long)

    /** Expands or collapses an action chip's structured detail. */
    fun toggleChip(messageId: Long)

    /** Expands or collapses an attachment's metadata under a user turn. */
    fun toggleAttachment(messageId: Long)

    /**
     * Accepts the queued memory suggestion behind the live chip. [rememberedText] is the chip's
     * remembered wording, kept in the transcript so a reload shows it as inert text.
     */
    fun acceptMemorySuggestion(id: Long, rememberedText: String)
}

/** Host commands: navigation, sharing, and the confirmation sheet. */
@Stable
interface ConversationHostActions {

    fun openList()

    fun openSettings()

    fun shareTranscript()

    fun confirm(allowed: Boolean)

    fun dismissConfirmation()

    /** Opens the system consent sheet for one screenshot of an app behind Jude. */
    fun readScreenScreenshot()
}

/** Developer voice tests, reachable once per entry. */
@Stable
interface ConversationDevActions {

    fun dismissDevPanel()

    fun devSpeak(text: String, language: String)

    /** Runs the developer loopback: listen, play the phrase, then stop listening. */
    fun devLoopback(phrase: String, language: String)
}

/**
 * Every command the conversation screen can send.
 *
 * The screen is stateless: it renders [ConversationScreenState] and calls this interface. The route
 * implements it over the ViewModel; host-only actions (navigation, share chooser, opening an
 * attachment) are forwarded to the navigation callbacks or the application-scoped session there.
 */
@Stable
interface ConversationActions :
    ConversationInputActions,
    ConversationTurnActions,
    ConversationTranscriptActions,
    ConversationHostActions,
    ConversationDevActions

/** A no-op action surface for `@Preview` composables. */
internal object PreviewConversationActions : ConversationActions {
    override fun send(text: String) = Unit
    override fun setComposer(text: String) = Unit
    override fun chooseAttachment() = Unit
    override fun takePhoto() = Unit
    override fun clearAttachment() = Unit
    override fun openAttachment(attachment: AttachmentMeta) = Unit
    override fun saveAttachment(attachment: AttachmentMeta) = Unit
    override fun startDictation() = Unit
    override fun stopDictation() = Unit
    override fun stop() = Unit
    override fun cancelTurn() = Unit
    override fun pauseResume() = Unit
    override fun toggleTextMode(): Boolean = true
    override fun setMode(text: Boolean) = Unit
    override fun startListening() = Unit
    override fun stopListening() = Unit
    override fun editAsText() = Unit
    override fun orbTap() = Unit
    override fun newConversation() = Unit
    override fun regenerate(messageId: Long) = Unit
    override fun openConversation(id: String) = Unit
    override fun retryQueued(requestId: String) = Unit
    override fun cancelQueued(requestId: String) = Unit
    override fun cancelTimer(id: Long) = Unit
    override fun toggleChip(messageId: Long) = Unit
    override fun toggleAttachment(messageId: Long) = Unit
    override fun acceptMemorySuggestion(id: Long, rememberedText: String) = Unit
    override fun openList() = Unit
    override fun openSettings() = Unit
    override fun shareTranscript() = Unit
    override fun confirm(allowed: Boolean) = Unit
    override fun dismissConfirmation() = Unit
    override fun readScreenScreenshot() = Unit
    override fun dismissDevPanel() = Unit
    override fun devSpeak(text: String, language: String) = Unit
    override fun devLoopback(phrase: String, language: String) = Unit
}
