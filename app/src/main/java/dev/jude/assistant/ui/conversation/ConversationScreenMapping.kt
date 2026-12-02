package dev.jude.assistant.ui.conversation

import dev.jude.assistant.actions.ActionChip
import dev.jude.assistant.actions.ConfirmationRequest
import dev.jude.assistant.conversation.Conversation
import dev.jude.assistant.conversation.Message
import dev.jude.assistant.conversation.StoredMessage
import dev.jude.assistant.session.AssistantUiState
import dev.jude.contracts.Card

/**
 * The screen's own state, and the function that folds it together with the session and the stored
 * transcript.
 *
 * Nothing here talks to Android, so the whole screen shape can be asserted from a plain unit test:
 * session state in, transcript in, one [ConversationScreenState] out.
 */

/** One settled reply kept on screen until the stored transcript catches up with it. */
internal data class SettledReply(val text: String, val card: Card?, val ordinal: Int?)

/** Screen-only input that never belongs to the session. */
internal data class ViewState(
    val conversationId: String,
    val composerText: String = "",
    val expandedChips: Set<Long> = emptySet(),
    val expandedAttachments: Set<Long> = emptySet(),
    val confirmation: ConfirmationRequest? = null,
    val devPanel: Boolean = false,
    val autoSend: Boolean = false,
    val level: Float = 0f,
    val streamCard: Card? = null,
    val streamOrdinal: Int? = null,
    val settled: SettledReply? = null,
    /** The live memory-suggestion chip; screen-only until the user accepts it. */
    val suggestion: SuggestionChip? = null,
    /** Staged hand-off text waiting for a conversation switch to finish loading its draft. */
    val stagedText: String? = null,
    val readScreenAvailable: Boolean = false,
    val readScreenConfirm: Boolean = false,
    val screenMessage: ReadScreenMessage? = null,
)

/**
 * Folds the three inputs into what the screen draws.
 *
 * A settled reply is the one case that is neither session nor store: it stays visible until the
 * stored transcript contains it, so a reply does not blink out between the stream ending and the
 * database write landing.
 */
internal fun conversationScreenState(
    ui: AssistantUiState,
    stored: Conversation?,
    view: ViewState,
    screenLabel: String?,
    greeting: Greeting,
): ConversationScreenState {
    val conversation = stored?.takeIf { it.id == ui.conversationId }
    val rows = storedRows(conversation?.messages.orEmpty(), view.suggestion?.storedText)
    val settled = view.settled?.takeIf { !storedReflects(stored, it) }
    val streaming = when {
        ui.streamingText.isNotEmpty() || view.streamCard != null -> StreamingReply(
            text = ui.streamingText,
            card = view.streamCard,
            targetOrdinal = ui.streamingTargetOrdinal,
        )

        settled != null -> StreamingReply(
            text = settled.text,
            card = settled.card,
            targetOrdinal = settled.ordinal,
        )

        else -> null
    }
    return ConversationScreenState(
        conversationId = ui.conversationId,
        rows = rows,
        streaming = streaming,
        assistantState = ui.assistantState,
        busyLabel = ui.busyLabel,
        partial = ui.partial,
        composerText = view.composerText,
        attachment = ui.attachment,
        error = ui.error?.message,
        notice = ui.notice,
        screenLabel = screenLabel,
        readScreenAvailable = view.readScreenAvailable,
        readScreenConfirm = view.readScreenConfirm,
        screenMessage = view.screenMessage,
        backendReachable = ui.backendReachable,
        textMode = ui.textMode,
        dictationActive = ui.dictationActive,
        dictationFinishing = ui.dictationFinishing,
        expandedChips = view.expandedChips,
        expandedAttachments = view.expandedAttachments,
        suggestion = view.suggestion,
        confirmation = view.confirmation,
        devPanel = view.devPanel,
        autoSend = view.autoSend,
        level = view.level,
        greeting = greeting,
    )
}

/** True when the stored transcript already contains this settled reply. */
internal fun storedReflects(conversation: Conversation?, settled: SettledReply): Boolean {
    if (conversation == null) return false
    val messages = conversation.messages
    val ordinal = settled.ordinal
    if (ordinal != null) {
        val index = assistantIndexFromEnd(messages, ordinal) ?: return false
        return messages[index].text == settled.text
    }
    val last = messages.lastOrNull { !it.fromUser && it.chip == null } ?: return false
    return last.text == settled.text
}

private fun assistantIndexFromEnd(messages: List<StoredMessage>, ordinal: Int): Int? {
    if (ordinal <= 0) return null
    var remaining = ordinal
    for (index in messages.indices.reversed()) {
        val message = messages[index]
        if (message.fromUser || message.chip != null) continue
        remaining--
        if (remaining == 0) return index
    }
    return null
}

/** 5..11 morning, 12..17 afternoon, otherwise evening, matching the old greeting. */
internal fun greetingFor(hour: Int): Greeting = when (hour) {
    in 5..11 -> Greeting.MORNING
    in 12..17 -> Greeting.AFTERNOON
    else -> Greeting.EVENING
}

/** Membership swap for a row's expanded flag. */
internal fun Set<Long>.toggle(id: Long): Set<Long> =
    if (contains(id)) this - id else this + id

/** Rebuilds the in-memory [Message] shape regenerate expects from the stored transcript. */
internal fun storedMessage(index: Int, stored: StoredMessage): Message = Message(
    id = index.toLong(),
    fromUser = stored.fromUser,
    text = stored.text,
    chip = stored.chip?.let { ActionChip(it.text, it.ok, it.detail, it.conversationId) },
    attachment = stored.attachment,
    usage = stored.usage,
    delivery = stored.delivery,
    deliveryError = stored.deliveryError,
    requestId = stored.requestId,
    card = stored.card,
)
