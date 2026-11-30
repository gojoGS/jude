package dev.jude.assistant.session

import android.app.Activity
import android.content.Context
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.jude.assistant.R
import dev.jude.assistant.backend.ChatAttachment
import dev.jude.assistant.capture.ScreenCaptureResult
import dev.jude.assistant.conversation.AssistantState
import dev.jude.assistant.conversation.AttachmentMeta
import dev.jude.assistant.conversation.Conversation
import dev.jude.assistant.conversation.ConversationUiEvent
import dev.jude.assistant.conversation.Message
import dev.jude.assistant.conversation.RegenerateTargets
import dev.jude.assistant.conversation.TurnContextBuilder
import dev.jude.assistant.conversation.isLive
import dev.jude.assistant.conversation.toMeta
import dev.jude.assistant.data.ConversationRepository
import dev.jude.assistant.data.SettingsRepository
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The application-scoped owner of the assistant turn.
 *
 * A conversation screen observes this session; it never owns the turn. Finishing a screen
 * therefore cannot dispose a live turn, speech queue, upload, or outbox hand-off: those belong to
 * the process and survive every activity lifecycle edge. Only process death ends them.
 *
 * All writes of user-visible state go through [state]. One-shot events that a transcript must draw
 * but cannot be derived from a snapshot (a user turn, a chip, a delta) go through [events].
 */
@Singleton
internal class AssistantSession internal constructor(
    private val deps: AssistantSessionDeps,
    private val conversationSwitcher: ConversationSwitcher,
    private val voiceTests: VoiceTestControlsImpl,
) : ConversationSwitching by conversationSwitcher, VoiceTestControls by voiceTests {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        conversations: ConversationRepository,
        settings: SettingsRepository,
        outbox: dev.jude.assistant.data.OutboxRepository,
    ) : this(
        AndroidAssistantSessionDeps(context, conversations, settings, outbox),
        ConversationSwitcher(),
        VoiceTestControlsImpl(),
    )

    private val scope = deps.scope
    private val conversations = deps.conversations

    @Volatile
    private var connectionValue = deps.settings.connection()

    @Volatile
    private var tokens = deps.tokens(connectionValue)

    @Volatile
    private var backend: BackendPort = deps.backend(connectionValue) { screenValues() }

    private val _state = MutableStateFlow(
        AssistantUiState(
            // Resolved from the repository in init: storage is suspend-first, so the session
            // starts without a thread and adopts the stored selection a moment later.
            conversationId = "",
            assistantState = AssistantState.IDLE,
            partial = "",
            busyLabel = "",
            textMode = false,
            dictationActive = false,
            dictationFinishing = false,
            attachment = null,
            backendReachable = null,
            offlineBlocked = false,
            error = null,
            notice = null,
            streamingText = "",
            streamingTargetOrdinal = null,
            replyUsage = null,
        ),
    )

    val state: StateFlow<AssistantUiState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<ConversationUiEvent>(
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /** Transcript events that are not a restorable snapshot value. */
    val events: SharedFlow<ConversationUiEvent> = _events.asSharedFlow()

    private val _screenLabel = MutableStateFlow<String?>(null)

    /** The app whose screen text is attached to the next turn, or null. */
    val screenLabel: StateFlow<String?> = _screenLabel.asStateFlow()

    @Volatile
    private var attachedScreen: ScreenCaptureResult? = null

    private var screenInTurn = false

    /** The bubble a reply in flight should rewrite, kept so a reattached screen can rebuild it. */
    val replyTargetMessageId: Long? get() = replyPipeline.replyTargetMessageId

    private val voice: VoicePort by lazy { deps.voice({ tokens }, voiceCallbacks) }

    private val speech: SpeechPort by lazy { deps.speech({ tokens }, speechCallbacks) }

    private val attachments: AttachmentPort by lazy {
        deps.attachments({ requireNotNull(backend.raw) { "backend not ready" } }, attachmentCallbacks)
    }

    private val outbox = SessionOutbox(
        conversations = conversations,
        scope = scope,
        io = deps.io,
        log = deps.log,
        port = deps.outbox,
        events = _events,
        strings = deps.strings,
        configured = { backend.configured },
        showError = { message, offline -> showError(message, offline) },
    )

    private val replyPipeline: ReplyPipeline by lazy {
        ReplyPipeline(
            deps = ReplyPipelineDeps(
                conversations = conversations,
                speech = speech,
                state = _state,
                events = _events,
                scope = scope,
                outbox = outbox,
                strings = deps.strings,
                log = deps.log,
            ),
            host = ReplyPipelineHost(
                applyState = { applySessionState(_state, it, deps.strings) },
                fail = { message -> showError(message) },
                clearScreen = { clearScreen() },
                screenInTurn = { screenInTurn },
            ),
            reply = { reply },
        )
    }

    private val reply: ReplyPort by lazy {
        deps.reply({ backend.transport }, replyPipeline) { runnable -> scope.launch { runnable.run() } }
    }

    private val text: (Int) -> String = deps.strings::get

    private val screenValues: () -> TurnContextBuilder.ScreenValues? = {
        attachedScreen?.takeIf { screenInTurn && it.hasText }?.let { capture ->
            TurnContextBuilder.ScreenValues(
                appLabel = capture.appLabel,
                packageName = capture.packageName,
                text = capture.text,
            )
        }
    }

    private val applyState: (AssistantState) -> Unit = { newState ->
        applySessionState(_state, newState, deps.strings)
    }

    private val onVoiceSegment: (String, String) -> Unit = { text, language ->
        val attachment = attachments.pending
        val meta = attachment?.toMeta()
        val requestId = UUID.randomUUID().toString()
        _events.tryEmit(ConversationUiEvent.UserTurn(text, meta, requestId))
        scope.launch {
            val conversationId = settledConversationId()
            appendUserTurn(conversations, scope, conversationId, text, meta, requestId)
            clearAttachment()
            screenInTurn = attachedScreen != null
            replyPipeline.expectReplacement(null, null)
            reply.start(text, language, attachment, replaceOrdinal = null, requestId = requestId)
        }
    }

    init {
        conversationSwitcher.bind(
            ConversationSwitcherDeps(
                conversations = conversations,
                state = _state,
                reply = { reply },
                voice = { voice },
                stopEverything = { stopEverything() },
                clearScreen = { clearScreen() },
                clearAttachment = { clearAttachment() },
                hasDraft = { id -> conversations.draft(id).isNotEmpty() },
            ),
        )
        voiceTests.bind({ speech }, { reply })
        scope.launch {
            val stored = conversations.activeId()
            _state.update { state ->
                if (state.conversationId.isBlank()) state.copy(conversationId = stored) else state
            }
        }
    }

    /**
     * The conversation a turn belongs to. The stored selection is resolved here rather than at
     * construction because storage is suspend-first; a turn can only start long after the first
     * read, and the guard keeps a late switch from being overwritten.
     */
    private suspend fun settledConversationId(): String {
        val current = _state.value.conversationId
        if (current.isNotBlank()) return current
        val stored = conversations.activeId()
        _state.update { it.copy(conversationId = stored) }
        return stored
    }

    private val voiceCallbacks = object : dev.jude.assistant.voice.VoiceTurnController.Callbacks {
        override fun onState(state: AssistantState) = applyState(state)

        override fun onLevel(level: Float) {
            _events.tryEmit(ConversationUiEvent.Level(level))
        }

        override fun onPartial(text: String) {
            _state.update { it.copy(partial = text) }
        }

        override fun onDictationPartial(text: String) {
            val merged = voice.mergeDictation(text.trim())
            _events.tryEmit(ConversationUiEvent.DictationPartial(merged))
        }

        override fun onSegment(text: String, language: String) = onVoiceSegment(text, language)

        override fun onDictationFinished(merged: String?) {
            _state.update { it.copy(dictationActive = voice.dictating, dictationFinishing = false) }
            _events.tryEmit(ConversationUiEvent.DictationFinished(merged))
        }

        override fun onDictationUi(active: Boolean) {
            _state.update {
                it.copy(
                    dictationActive = active,
                    dictationFinishing = if (active) it.dictationFinishing else false,
                )
            }
            _events.tryEmit(ConversationUiEvent.DictationUi(active))
        }

        override fun onDictationFinishingUi() {
            _state.update { it.copy(dictationFinishing = true) }
            _events.tryEmit(ConversationUiEvent.DictationFinishing)
        }

        override fun onTranscribing() = setBusy(text(R.string.conversation_status_transcribing))

        override fun onNoSpeech() =
            _state.update { it.copy(notice = text(R.string.conversation_hint_nothing_heard)) }

        override fun onError(message: String) = showError(message)

        override fun isReplyBusy(): Boolean = reply.awaiting || speech.active
    }

    private val speechCallbacks = object : dev.jude.assistant.voice.SpeechQueue.Callbacks {
        override fun isListening(): Boolean = voice.listening

        override fun isReplyComplete(): Boolean = reply.complete

        override fun currentState(): AssistantState = state.value.assistantState

        override fun onState(state: AssistantState) = applyState(state)

        override fun onError(message: String) = showError(message)
    }

    private val attachmentCallbacks = object : dev.jude.assistant.capture.AttachmentFlow.Callbacks {
        override fun onPendingChanged() {
            _state.update { it.copy(attachment = attachments.pending?.toMeta()) }
            _events.tryEmit(ConversationUiEvent.PendingAttachmentChanged)
        }

        override fun onError(message: String) = showError(message)
    }

    // ------------------------------------------------------------------ state

    val busy: Boolean
        get() = voice.active || reply.awaiting || speech.active || speech.hasPending

    val replyAwaiting: Boolean get() = reply.awaiting

    /** Conversation that owns the streaming reply, even if the screen switched away. */
    val replyConversationId: String get() = reply.conversationId

    val listening: Boolean get() = voice.listening

    val dictating: Boolean get() = voice.dictating

    val speaking: Boolean get() = speech.active

    val isConfigured: Boolean get() = backend.configured

    private var devTestsShownValue = false

    val devTestsShown: Boolean get() = devTestsShownValue

    val pendingAttachment: ChatAttachment? get() = attachments.pending

    val connection get() = connectionValue

    fun markDevTestsShown() {
        devTestsShownValue = true
    }

    fun setActiveConversationId(id: String) = _state.update { it.copy(conversationId = id) }

    fun setTextMode(text: Boolean, animate: Boolean = true) {
        _state.update { it.copy(textMode = text) }
        _events.tryEmit(ConversationUiEvent.ModeChanged(text, animate))
    }

    /** Swipes and the composer toggle: only a quiet conversation may swap modes. */
    fun toggleTextMode(): Boolean {
        val current = state.value
        if (current.assistantState != AssistantState.IDLE &&
            current.assistantState != AssistantState.ERROR
        ) {
            return false
        }
        if (busy) return false
        setTextMode(!current.textMode)
        return true
    }

    fun setBusy(label: String) = _state.update { it.copy(busyLabel = label) }

    fun setIdle() = applyState(AssistantState.IDLE)

    fun clearReachability() = _state.update { it.copy(backendReachable = null) }

    /** Returning from Settings with readback off: stop the sentence that is already playing. */
    fun stopSpeech() = speech.cancel()

    // ------------------------------------------------------------ developer tests

    fun showError(message: String, offline: Boolean = false) {
        voice.abort()
        reply.settle()
        speech.cancel()
        if (screenInTurn) clearScreen()
        replyPipeline.clearTarget()
        _state.update {
            it.copy(
                assistantState = AssistantState.ERROR,
                error = UiError(message, offline),
                notice = null,
                offlineBlocked = offline,
                streamingText = "",
                streamingTargetOrdinal = null,
            )
        }
    }

    fun onProbeResult(reachable: Boolean) {
        val changed = state.value.backendReachable != reachable
        _state.update { it.copy(backendReachable = reachable) }
        if (changed) {
            deps.log.add(if (reachable) "Backend reachable" else "Backend unreachable")
        }
        when {
            state.value.assistantState == AssistantState.IDLE && changed ->
                applyState(AssistantState.IDLE)
            reachable && state.value.offlineBlocked &&
                state.value.assistantState == AssistantState.ERROR ->
                applyState(AssistantState.IDLE)
        }
    }

    fun probe(onResult: (Boolean) -> Unit) {
        backend.probe { reachable -> scope.launch { onResult(reachable) } }
    }

    // --------------------------------------------------------------- engines

    /**
     * Settings is the only place the endpoint changes. Rebuild the clients on return instead of
     * waiting for a process restart, but never while a turn or reply is in flight.
     *
     * Returns true when the clients were rebuilt, so the screen can reset the reachability hint.
     */
    fun refreshEnginesIfEndpointChanged(): Boolean {
        val updated = deps.settings.connection()
        if (updated == connectionValue) return false
        if (busy) return false
        tokens = deps.tokens(updated)
        backend = deps.backend(updated) { screenValues() }
        connectionValue = updated
        return true
    }

    // -------------------------------------------------------------- listening

    /** The offline pre-check, before capture exists: same copy and probe retry as before. */
    fun blockForOffline() {
        deps.log.add("Voice turn blocked: backend unreachable")
        showError(text(R.string.conversation_error_laptop_offline_type), offline = true)
    }

    fun startListening() {
        stopEverything(setIdle = false)
        // Capture starts now, before any key fetch or socket: the pre-roll covers both.
        voice.startTurn()
    }

    fun stopListening() = voice.stopListening()

    fun resumeListening() = voice.resumeListening()

    fun pauseListening() = voice.pauseListening()

    fun cancelVoiceTurn() = voice.cancelTurn()

    // -------------------------------------------------------------- composer

    fun startDictation(base: String) {
        stopEverything()
        voice.startDictation(base)
    }

    fun stopDictation() = voice.stopDictation()

    fun cancelDictation() = voice.cancelDictation()

    fun onCapturePause() = voice.onPauseCapture()

    fun canSend(text: String): Boolean = text.isNotBlank() || attachments.pending != null

    /**
     * Long-press on an assistant bubble: resend the user turn that produced it and stream the
     * replacement into the same bubble. Returns false when the turn cannot be recovered or the
     * phone is busy.
     */
    fun regenerate(assistantMessageOrdinalFromEnd: Int, messages: List<Message>): Boolean {
        if (busy) return false
        val assistantId = assistantIdAt(messages, assistantMessageOrdinalFromEnd) ?: return false
        val target = RegenerateTargets.find(messages, assistantId) ?: return false
        val stored = target.attachment
        val attachment = if (stored != null && !stored.id.isNullOrBlank()) {
            ChatAttachment(
                name = stored.name,
                mime = stored.mime ?: "application/octet-stream",
                size = stored.size,
                base64 = "",
                id = stored.id,
            )
        } else {
            null
        }
        voice.cancelDictation()
        speech.cancel()
        replyPipeline.expectReplacement(assistantId, target.assistantOrdinalFromEnd)
        // Regenerating an old turn is not a new screen question; never leak a pending capture into it.
        screenInTurn = false
        reply.start(
            target.userText,
            typedLanguage(),
            attachment,
            replaceOrdinal = target.assistantOrdinalFromEnd,
            requestId = null,
        )
        return true
    }

    fun sendTyped(text: String) {
        val attachment = attachments.pending
        voice.cancelDictation()
        // A typed turn interrupts an in-flight voice turn or spoken reply, like tapping the orb.
        if (interruptsForTypedTurn(voice.listening, reply.awaiting, speech.active, speech.hasPending)) {
            stopEverything(setIdle = false)
        }
        val meta = attachment?.toMeta()
        val requestId = UUID.randomUUID().toString()
        _events.tryEmit(ConversationUiEvent.UserTurn(text, meta, requestId))
        scope.launch {
            val conversationId = settledConversationId()
            appendUserTurn(conversations, scope, conversationId, text, meta, requestId)
            clearAttachment()
            screenInTurn = attachedScreen != null
            replyPipeline.expectReplacement(null, null)
            reply.start(text, typedLanguage(), attachment, replaceOrdinal = null, requestId = requestId)
        }
    }

    // ------------------------------------------------------------ attachments

    fun chooseAttachment(launch: (Array<String>) -> Unit) = attachments.choose(launch)

    fun loadAttachment(uri: Uri) = attachments.load(uri)

    fun openAttachment(activity: Activity, attachment: AttachmentMeta) =
        attachments.open(activity, attachment)

    fun clearAttachment() = attachments.clear()

    // ----------------------------------------------------------- screen text

    /**
     * Attaches a screen read to the next turn. The text stays in memory until that turn ends or the
     * user dismisses the banner; it never reaches a store, draft, outbox entry, or event log.
     */
    fun attachScreen(capture: ScreenCaptureResult): Boolean {
        if (!capture.hasText) return false
        attachedScreen = capture
        screenInTurn = false
        _screenLabel.value = capture.appLabel
        _events.tryEmit(ConversationUiEvent.ScreenAttached(capture.appLabel))
        return true
    }

    /** The banner's Stop action and every turn/error path that ends a capture. */
    fun clearScreen() {
        attachedScreen = null
        screenInTurn = false
        if (_screenLabel.value == null) return
        _screenLabel.value = null
        _events.tryEmit(ConversationUiEvent.ScreenCleared)
    }

    // ----------------------------------------------------------- reply/turn

    /** Interrupt: drop capture, speech, and the turn, keeping whatever text was streamed. */
    fun stopEverything(setIdle: Boolean = true) {
        voice.stopCaptureForInterrupt()
        speech.cancel()
        speech.resetBuffer()
        reply.stop()
        // Only a capture already given to a turn ends here; a fresh capture still waits for its turn.
        if (screenInTurn) clearScreen()
        val settled = reply.textSnapshot
        _state.update {
            it.copy(
                partial = "",
                streamingText = "",
                streamingTargetOrdinal = null,
                replyUsage = null,
            )
        }
        replyPipeline.clearTarget()
        _events.tryEmit(ConversationUiEvent.ReplySettled(settled))
        if (setIdle) applyState(AssistantState.IDLE)
    }

    // --------------------------------------------------------------- outbox

    /** The transcript's Cancel action on a waiting or failed turn. */
    fun cancelQueued(requestId: String) = outbox.cancel(requestId)

    /** The transcript's Retry action on a definitively failed turn. */
    fun retryQueued(requestId: String) = outbox.retry(requestId)

    // ---------------------------------------------------------------- helpers
}

private fun applySessionState(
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

private fun interruptsForTypedTurn(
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
private fun typedLanguage(): String {
    val language = Locale.getDefault().language
    return if (language == "en" || language == "hu") language else "en"
}

private fun appendUserTurn(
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

private fun assistantIdAt(messages: List<Message>, ordinalFromEnd: Int): Long? {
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

