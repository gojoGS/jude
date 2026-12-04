package dev.jude.assistant.session

import dev.jude.assistant.R
import dev.jude.assistant.actions.ActionCopy
import dev.jude.assistant.actions.ToolStatus
import dev.jude.assistant.backend.ChatAttachment
import dev.jude.assistant.conversation.AssistantState
import dev.jude.assistant.conversation.Conversation
import dev.jude.assistant.conversation.ConversationUiEvent
import dev.jude.assistant.conversation.ReplyTurn
import dev.jude.assistant.conversation.TurnUsage
import dev.jude.assistant.conversation.toMeta
import dev.jude.assistant.data.ConversationRepository
import dev.jude.assistant.data.LocalJson
import dev.jude.contracts.Card
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Everything a [ReplyPipeline] writes through, bundled so the pipeline's constructor stays small.
 */
internal class ReplyPipelineDeps(
    val conversations: ConversationRepository,
    val speech: SpeechPort,
    val state: MutableStateFlow<AssistantUiState>,
    val events: MutableSharedFlow<ConversationUiEvent>,
    val scope: CoroutineScope,
    val outbox: SessionOutbox,
    val strings: SessionStrings,
    val log: SessionLog,
)

/** Session callbacks the reply pipeline cannot own itself. */
internal class ReplyPipelineHost(
    val applyState: (AssistantState) -> Unit,
    val fail: (String) -> Unit,
    val clearScreen: () -> Unit,
    val screenInTurn: () -> Boolean,
)

/**
 * Owns one streaming reply: its state writes, persistence at finish, speech feed, and outbox
 * hand-off.
 */
internal class ReplyPipeline(
    private val deps: ReplyPipelineDeps,
    private val host: ReplyPipelineHost,
    private val reply: () -> ReplyPort,
) : ReplyTurn.Callbacks {

    private val conversations = deps.conversations
    private val speech = deps.speech
    private val state = deps.state
    private val events = deps.events
    private val scope = deps.scope
    private val outbox = deps.outbox
    private val strings = deps.strings
    private val log = deps.log

    private var pendingReplaceId: Long? = null
    private var pendingReplaceOrdinal: Int? = null
    private var replyCard: Card? = null

    /** The bubble a reply in flight rewrites, kept so a reattached screen can rebuild it. */
    var replyTargetMessageId: Long? = null
        private set

    /** The next turn rewrites this assistant bubble instead of opening a new one. */
    fun expectReplacement(messageId: Long?, ordinal: Int?) {
        pendingReplaceId = messageId
        pendingReplaceOrdinal = ordinal
    }

    fun clearTarget() {
        replyTargetMessageId = null
    }

    override fun conversationId(): String = state.value.conversationId

    override fun isActive(): Boolean = true

    override fun onTurnStarted(language: String) {
        speech.replyLanguage = language
        speech.resetBuffer()
        replyCard = null
        val target = pendingReplaceId
        val ordinal = pendingReplaceOrdinal
        pendingReplaceId = null
        pendingReplaceOrdinal = null
        replyTargetMessageId = target
        state.update {
            it.copy(streamingText = "", streamingTargetOrdinal = ordinal, replyUsage = null)
        }
        val event = if (target != null) {
            ConversationUiEvent.RegenerateStarted(target)
        } else {
            ConversationUiEvent.ReplyStarted
        }
        events.tryEmit(event)
    }

    override fun onState(state: AssistantState) = host.applyState(state)

    override fun onDelta(delta: String, text: String) {
        speech.appendReply(delta)
        state.update { it.copy(streamingText = text) }
        events.tryEmit(ConversationUiEvent.ReplyDelta(text))
    }

    override fun onCard(card: Card) {
        replyCard = card
        events.tryEmit(ConversationUiEvent.TranscriptCardEvent(card))
    }

    override fun onActionLog(tool: String, summary: String, ok: Boolean) =
        log.addAction(tool, ok, summary)

    override fun onFinished(text: String) = finish(text)

    override fun onCancelled(text: String) {
        speech.cancel()
        finish(text)
        host.clearScreen()
        if (state.value.assistantState != AssistantState.LISTENING) {
            host.applyState(AssistantState.IDLE)
        }
    }

    override fun onTool(name: String, running: Boolean) {
        if (state.value.assistantState != AssistantState.THINKING) return
        val thinking = strings.get(R.string.conversation_status_thinking)
        val busy = if (running) ToolStatus.label(name) ?: thinking else thinking
        state.update { it.copy(busyLabel = busy) }
    }

    override fun onUsage(usage: TurnUsage) {
        if (!usage.isEmpty()) {
            val conversationId = reply().conversationId
            scope.launch { conversations.addUsage(conversationId, usage) }
        }
    }

    override fun onNotice(text: String, ok: Boolean) {
        events.tryEmit(ConversationUiEvent.TranscriptNotice(text, ok))
        appendChip(reply().conversationId, text, ok, null)
    }

    override fun onRecall(
        conversationId: String,
        title: String,
        updatedAt: Long,
        snippet: String,
    ) {
        val chip = ActionCopy.recallChip(conversationId, title, updatedAt)
        events.tryEmit(ConversationUiEvent.TranscriptChip(chip))
        appendChip(reply().conversationId, chip.text, chip.ok, conversationId)
    }

    /**
     * A queued memory suggestion becomes a live chip only. The transcript row is written once the
     * user accepts it, so a reload shows the remembered text and offers no action.
     */
    override fun onMemorySuggestion(id: Long, key: String, value: String) {
        events.tryEmit(
            ConversationUiEvent.TranscriptChip(ActionCopy.memorySuggestionChip(id, key, value)),
        )
    }

    override fun onError(message: String) = host.fail(message)

    override fun onUnreachable(
        requestId: String?,
        userText: String,
        language: String,
        attachment: ChatAttachment?,
    ): Boolean {
        if (requestId == null) return false
        if (host.screenInTurn()) host.clearScreen()
        val conversationId = reply().conversationId
        host.applyState(AssistantState.IDLE)
        outbox.queue(conversationId, requestId, userText, language, attachment)
        return true
    }

    override fun storeAttachmentId(conversationId: String, id: String): Conversation? {
        scope.launch {
            conversations.setAttachmentId(conversationId, id)?.let { conversations.push(it) }
        }
        // Deliberately null for the synchronous callback: the launched write pushes the update.
        return null
    }

    override fun onAttachmentUploaded(attachment: ChatAttachment, conversationId: String) {
        if (conversationId == state.value.conversationId) {
            events.tryEmit(ConversationUiEvent.AttachmentUploaded(attachment.toMeta()))
        }
    }

    override fun storeAssistant(
        conversationId: String,
        text: String,
        usage: TurnUsage?,
    ): Conversation? {
        scope.launch {
            val updated = conversations.upsertAssistant(conversationId, text, usage, cardJson())
            conversations.push(updated)
        }
        // Deliberately null for the synchronous callback: the launched write pushes the update.
        return null
    }

    override fun push(conversation: Conversation?) {
        conversation?.let { updated -> scope.launch { conversations.push(updated) } }
    }

    private fun finish(text: String) {
        speech.finishReply()
        val usage = reply().reportedUsage
        val card = replyCard
        state.update {
            it.copy(streamingText = "", streamingTargetOrdinal = null, replyUsage = usage)
        }
        replyTargetMessageId = null
        events.tryEmit(ConversationUiEvent.ReplyFinished(text, usage))
        val ordinal = reply().replaceOrdinal
        val conversationId = reply().conversationId
        val cardJson = cardJson()
        scope.launch {
            // One write per turn: streaming deltas only touch the UI. Regenerate rewrites the turn
            // that was long-pressed instead of appending a second assistant reply.
            if (ordinal != null) {
                conversations.replaceAssistant(conversationId, ordinal, text, usage, cardJson)
                    ?.let { conversations.push(it) }
            } else {
                val updated = conversations.upsertAssistant(conversationId, text, usage, cardJson)
                conversations.push(updated)
            }
        }
        replyCard = null
        reply().clearReplacement()
        if (host.screenInTurn()) host.clearScreen()
        if (!speech.active && !speech.hasPending &&
            state.value.assistantState != AssistantState.LISTENING
        ) {
            host.applyState(AssistantState.IDLE)
        }
    }

    private fun appendChip(
        conversationId: String,
        text: String,
        ok: Boolean,
        link: String?,
    ) {
        scope.launch {
            val updated = conversations.appendChip(conversationId, text, ok, null, link)
            conversations.push(updated)
        }
    }

    private fun cardJson(): String? = replyCard?.let { LocalJson.encode(Card.serializer(), it) }
}

