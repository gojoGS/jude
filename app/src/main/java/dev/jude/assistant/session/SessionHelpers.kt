package dev.jude.assistant.session

import dev.jude.assistant.R
import dev.jude.assistant.conversation.AssistantState
import dev.jude.assistant.conversation.AttachmentMeta
import dev.jude.assistant.conversation.Message
import dev.jude.assistant.data.ConversationRepository
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Pure helpers the session uses for state writing and turn bookkeeping. They live outside
 * [AssistantSession] so the session file stays at the size its budget allows.
 */
internal fun applySessionState(
    flow: MutableStateFlow<AssistantUiState>,
    newState: AssistantState,
    strings: SessionStrings,
) {
    val busy = when (newState) {
        AssistantState.SENDING -> strings.get(R.string.conversation_status_sending)
        AssistantState.THINKING -> strings.get(R.string.conversation_status_thinking)
        else -> flow.value.busyLabel
    }
    flow.update {
        it.copy(
            assistantState = newState,
            error = null,
            notice = null,
            offlineBlocked = if (newState == AssistantState.IDLE) false else it.offlineBlocked,
            busyLabel = busy,
        )
    }
}

internal fun interruptsForTypedTurn(
    listening: Boolean,
    awaiting: Boolean,
    speaking: Boolean,
    hasPending: Boolean,
): Boolean = listening || awaiting || speaking || hasPending

/**
 * Typed messages have no STT language identification. The same hint pins the reply language and
 * picks the TTS voice: only English and Hungarian are supported, so any other system locale falls
 * back to English. Hungarian typing on an English phone reads back in English.
 */
internal fun typedLanguage(): String {
    val language = Locale.getDefault().language
    return if (language == "en" || language == "hu") language else "en"
}

internal fun appendUserTurn(
    conversations: ConversationRepository,
    scope: CoroutineScope,
    conversationId: String,
    text: String,
    attachment: AttachmentMeta?,
    requestId: String,
) {
    scope.launch {
        val updated = conversations.appendUser(conversationId, text, attachment, requestId)
        conversations.push(updated)
    }
}

internal fun assistantIdAt(messages: List<Message>, ordinalFromEnd: Int): Long? {
    if (ordinalFromEnd <= 0) return null
    var remaining = ordinalFromEnd
    for (position in messages.indices.reversed()) {
        val message = messages[position]
        if (!message.fromUser && message.chip == null) {
            remaining--
            if (remaining == 0) return message.id
        }
    }
    return null
}
