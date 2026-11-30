package dev.jude.assistant.session

import dev.jude.assistant.conversation.Conversation
import dev.jude.assistant.data.ConversationRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update

/** Conversation switching. */
internal interface ConversationSwitching {
    suspend fun newConversation(): Conversation
    suspend fun selectConversation(id: String): Conversation?
    suspend fun syncActiveFromStore(): Conversation?
}

/** Everything [ConversationSwitcher] drives, supplied once at session construction. */
internal class ConversationSwitcherDeps(
    val conversations: ConversationRepository,
    val state: MutableStateFlow<AssistantUiState>,
    val reply: () -> ReplyPort,
    val voice: () -> VoicePort,
    val stopEverything: () -> Unit,
    val clearScreen: () -> Unit,
    val clearAttachment: () -> Unit,
    val hasDraft: suspend (String) -> Boolean,
)

/**
 * Stops the current turn and moves the session to a reused, new, or selected conversation.
 */
internal class ConversationSwitcher : ConversationSwitching {

    private lateinit var deps: ConversationSwitcherDeps

    fun bind(deps: ConversationSwitcherDeps) {
        this.deps = deps
    }

    override suspend fun newConversation(): Conversation {
        val current = deps.conversations.observeActive().first()
        startSwitch()
        if (current.messages.isEmpty() && !deps.hasDraft(current.id)) {
            // The current thread is already the new one: the composer text and a staged
            // attachment still belong to it.
            reuse(current)
            return current
        }
        deps.clearAttachment()
        val conversation = deps.conversations.create()
        moveTo(conversation)
        return conversation
    }

    override suspend fun selectConversation(id: String): Conversation? {
        if (id == deps.state.value.conversationId) return null
        val conversation = deps.conversations.observeAll().first()
            .firstOrNull { it.id == id } ?: return null
        startSwitch()
        deps.conversations.select(id)
        moveTo(conversation)
        return conversation
    }

    override suspend fun syncActiveFromStore(): Conversation? {
        val stored = deps.conversations.activeId()
        if (stored == deps.state.value.conversationId) return null
        return selectConversation(stored)
    }

    private fun startSwitch() {
        deps.reply().invalidate()
        deps.voice().cancelDictation()
        deps.stopEverything()
        deps.clearScreen()
    }

    private fun reuse(conversation: Conversation) {
        deps.state.update { it.copy(conversationId = conversation.id) }
        deps.reply().clearText()
    }

    private fun moveTo(conversation: Conversation) {
        deps.clearAttachment()
        deps.state.update { it.copy(conversationId = conversation.id) }
        deps.reply().clearText()
    }
}
