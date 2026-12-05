package dev.jude.assistant.ui.conversation

import dev.jude.assistant.actions.ActionChipRecorder
import dev.jude.assistant.actions.ActionEventSource
import dev.jude.assistant.actions.ActionEvents
import dev.jude.assistant.capture.CaptureStaging
import dev.jude.assistant.conversation.Conversation
import dev.jude.assistant.conversation.ConversationUiEvent
import dev.jude.assistant.data.ActionDetailJson
import dev.jude.assistant.data.ConversationRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Folds the session and the stored transcript into the ViewModel's own state.
 *
 * These are the flows that used to sit inside the ViewModel: a conversation switch loads that
 * thread's draft, a session event updates the streaming card or the level, and a settled reply is
 * dropped once the store contains it. Keeping them here means the ViewModel reads as assembly plus
 * commands rather than as three subscriptions and their handlers.
 */
internal class ConversationBridge(
    private val session: ConversationSessionPort,
    private val repository: ConversationRepository,
    private val conversation: SharedFlow<Conversation?>,
    private val viewState: MutableStateFlow<ViewState>,
    private val scope: CoroutineScope,
    /** Applies dictation text through the ViewModel, which also persists it as a draft. */
    private val onComposerText: (String) -> Unit,
) {

    private var chips: ActionChipRecorder? = null

    fun start() {
        collectConversationChanges()
        collectSessionEvents()
        collectSettledReplies()
    }

    /** Registers while the conversation screen is visible; tests pass their own event source. */
    fun startActionChips(events: ActionEventSource? = null) {
        if (chips != null) return
        chips = ActionChipRecorder(
            events = events ?: ActionEvents,
            scope = scope,
            conversationId = {
                if (session.replyAwaiting) {
                    session.replyConversationId
                } else {
                    session.state.value.conversationId
                }
            },
            append = { id, chip ->
                val updated = repository.appendChip(
                    conversationId = id,
                    text = chip.text,
                    ok = chip.ok,
                    detailJson = chip.detail?.let(ActionDetailJson::encode),
                    conversationIdLink = chip.conversationId,
                )
                repository.push(updated)
            },
        ).also { it.start() }
    }

    fun stopActionChips() {
        chips?.stop()
        chips = null
    }

    private fun collectConversationChanges() {
        scope.launch {
            session.state
                .map { it.conversationId }
                .distinctUntilChanged()
                .filter { it.isNotBlank() }
                .collect { id -> switchDraft(id) }
        }
    }

    private suspend fun switchDraft(id: String) {
        val previous = viewState.value
        if (previous.conversationId == id) return
        if (previous.conversationId.isNotBlank()) {
            repository.saveDraft(previous.conversationId, previous.composerText)
        }
        val pending = previous.stagedText
        val draft = repository.draft(id)
        val composer = if (pending == null) draft else CaptureStaging.combineText(draft, pending)
        if (pending != null) repository.saveDraft(id, composer)
        viewState.update {
            it.copy(
                conversationId = id,
                composerText = composer,
                stagedText = null,
                streamCards = emptyList(),
                streamOrdinal = null,
                settled = null,
                expandedChips = emptySet(),
                expandedAttachments = emptySet(),
                suggestion = null,
            )
        }
    }

    private fun collectSessionEvents() {
        scope.launch {
            session.events.collect { event -> onSessionEvent(event) }
        }
    }

    private fun onSessionEvent(event: ConversationUiEvent) {
        when (event) {
            is ConversationUiEvent.TranscriptCardEvent ->
                viewState.update { it.copy(streamCards = it.streamCards + event.card) }

            ConversationUiEvent.ReplyStarted, is ConversationUiEvent.RegenerateStarted ->
                viewState.update {
                    it.copy(
                        streamCards = emptyList(),
                        streamOrdinal = session.state.value.streamingTargetOrdinal,
                        settled = null,
                        suggestion = null,
                    )
                }

            is ConversationUiEvent.TranscriptChip -> event.chip.suggestion?.let { ref ->
                viewState.update {
                    it.copy(suggestion = SuggestionChip(ref.id, ref.key, ref.value))
                }
            }

            is ConversationUiEvent.ReplyDelta -> viewState.update {
                it.copy(streamOrdinal = session.state.value.streamingTargetOrdinal)
            }

            is ConversationUiEvent.ReplyFinished -> settle(event.text)
            is ConversationUiEvent.ReplySettled -> settle(event.text)
            is ConversationUiEvent.DictationPartial -> onComposerText(event.merged)
            is ConversationUiEvent.DictationFinished -> event.merged?.let(onComposerText)
            is ConversationUiEvent.Level -> viewState.update {
                it.copy(level = event.level.coerceIn(0f, 1f))
            }

            else -> Unit
        }
    }

    private fun settle(text: String) {
        val view = viewState.value
        viewState.update {
            it.copy(
                streamCards = emptyList(),
                settled = if (text.isBlank()) {
                    null
                } else {
                    SettledReply(text = text, cards = view.streamCards, ordinal = view.streamOrdinal)
                },
            )
        }
    }

    /** Drops the settled overlay once the store holds the same reply, so nothing renders twice. */
    private fun collectSettledReplies() {
        scope.launch {
            conversation.collect { stored ->
                val settled = viewState.value.settled ?: return@collect
                if (storedReflects(stored, settled)) {
                    viewState.update { it.copy(settled = null) }
                }
            }
        }
    }
}
