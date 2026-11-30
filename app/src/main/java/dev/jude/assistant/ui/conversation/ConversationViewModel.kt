package dev.jude.assistant.ui.conversation

import android.app.Activity
import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.jude.assistant.actions.ActionChip
import dev.jude.assistant.actions.ConfirmationRequest
import dev.jude.assistant.capture.CaptureStaging
import dev.jude.assistant.capture.ScreenCaptureResult
import dev.jude.assistant.capture.ScreenCaptureStatus
import dev.jude.assistant.conversation.AssistantState
import dev.jude.assistant.conversation.AttachmentMeta
import dev.jude.assistant.conversation.Conversation
import dev.jude.assistant.conversation.ConversationExport
import dev.jude.assistant.conversation.ConversationListModel
import dev.jude.assistant.conversation.ConversationUiEvent
import dev.jude.assistant.conversation.Message
import dev.jude.assistant.conversation.RegenerateTargets
import dev.jude.assistant.conversation.StoredMessage
import dev.jude.assistant.data.ConversationRepository
import dev.jude.assistant.data.ConversationSettings
import dev.jude.assistant.session.AssistantSession
import dev.jude.assistant.session.AssistantUiState
import dev.jude.contracts.Card
import java.io.File
import java.time.LocalTime
import javax.inject.Inject
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** How long the composer waits after a keystroke before the draft is written. */
private const val DRAFT_DEBOUNCE_MS = 300L

/**
 * The session surface the ViewModel needs.
 *
 * The production adapter forwards to the application-scoped [AssistantSession]; tests supply a
 * fake. The ViewModel never constructs an engine, never owns the turn, and never keeps a screen
 * reference past a call.
 */
internal interface ConversationSessionPort :
    ConversationPortTurnCommands,
    ConversationPortQueueCommands,
    ConversationPortDevCommands {

    val state: StateFlow<AssistantUiState>

    val events: SharedFlow<ConversationUiEvent>

    val listening: Boolean

    val devTestsShown: Boolean

    /** App whose visible text is attached to the next turn, or null. */
    val screenLabel: StateFlow<String?>

    /** True while the session still owns a reply; a remote pull must not reload under it. */
    val replyAwaiting: Boolean

    /** True while a turn, reply, dictation, or speech is in flight. */
    val busy: Boolean

    /** False when no backend URL/token is saved. */
    val isConfigured: Boolean
}

/** Turn and mode commands; one call each, forwarded verbatim. */
internal interface ConversationPortTurnCommands {

    fun sendTyped(text: String)

    fun canSend(text: String): Boolean

    fun stopEverything()

    fun cancelVoiceTurn()

    fun stopListening()

    fun pauseListening()

    fun resumeListening()

    fun startListening()

    fun startDictation(base: String)

    fun stopDictation()

    fun cancelDictation()

    fun setTextMode(text: Boolean, animate: Boolean)

    fun toggleTextMode(): Boolean

    fun setActiveConversationId(id: String)

    suspend fun newConversation(): Conversation

    /** Drops the attached screen text at the user's request. */
    fun clearScreen()

    /** Attaches one capture to the next turn; false when the session is busy. */
    fun attachScreen(result: ScreenCaptureResult): Boolean
}

/** Transcript and attachment commands. */
internal interface ConversationPortQueueCommands {

    fun retryQueued(requestId: String)

    fun cancelQueued(requestId: String)

    fun regenerate(assistantId: Long, messages: List<Message>): Boolean

    fun clearAttachment()

    fun chooseAttachment(launch: (Array<String>) -> Unit)

    /** Loads the picked document bytes into the pending attachment. */
    fun loadAttachment(uri: Uri)

    /** Downloads (when needed) and opens an attachment with an external viewer. */
    fun openAttachment(activity: Activity, attachment: AttachmentMeta)
}

/** Reachability probing and the developer voice tests. */
internal interface ConversationPortDevCommands {

    fun probe(onResult: (Boolean) -> Unit)

    fun onProbeResult(reachable: Boolean)

    fun blockForOffline()

    fun markDevTestsShown()

    fun setSpeechLanguage(language: String)

    fun speak(text: String, language: String, explicit: Boolean)

    fun playPhrase(text: String, language: String, onFailure: (Throwable) -> Unit)

    fun settleReply()

    fun showError(message: String)
}

/** Forwards every port call to the process-scoped session. */
internal class AssistantSessionPort(private val session: AssistantSession) : ConversationSessionPort {

    override val state: StateFlow<AssistantUiState> get() = session.state

    override val events: SharedFlow<ConversationUiEvent> get() = session.events

    override val listening: Boolean get() = session.listening

    override val devTestsShown: Boolean get() = session.devTestsShown

    override val screenLabel: StateFlow<String?> get() = session.screenLabel

    override val replyAwaiting: Boolean get() = session.replyAwaiting

    override val busy: Boolean get() = session.busy

    override val isConfigured: Boolean get() = session.isConfigured

    override fun sendTyped(text: String) = session.sendTyped(text)

    override fun canSend(text: String): Boolean = session.canSend(text)

    override fun stopEverything() = session.stopEverything()

    override fun cancelVoiceTurn() = session.cancelVoiceTurn()

    override fun stopListening() = session.stopListening()

    override fun pauseListening() = session.pauseListening()

    override fun resumeListening() = session.resumeListening()

    override fun startListening() = session.startListening()

    override fun startDictation(base: String) = session.startDictation(base)

    override fun stopDictation() = session.stopDictation()

    override fun cancelDictation() = session.cancelDictation()

    override fun chooseAttachment(launch: (Array<String>) -> Unit) = session.chooseAttachment(launch)

    override fun setTextMode(text: Boolean, animate: Boolean) = session.setTextMode(text, animate)

    override fun toggleTextMode(): Boolean = session.toggleTextMode()

    override fun setActiveConversationId(id: String) = session.setActiveConversationId(id)

    override suspend fun newConversation(): Conversation = session.newConversation()

    override fun clearScreen() = session.clearScreen()

    override fun attachScreen(result: ScreenCaptureResult): Boolean =
        session.attachScreen(result)

    override fun retryQueued(requestId: String) = session.retryQueued(requestId)

    override fun cancelQueued(requestId: String) = session.cancelQueued(requestId)

    override fun regenerate(assistantId: Long, messages: List<Message>): Boolean {
        val target = RegenerateTargets.find(messages, assistantId) ?: return false
        return session.regenerate(target.assistantOrdinalFromEnd, messages)
    }

    override fun probe(onResult: (Boolean) -> Unit) = session.probe(onResult)

    override fun onProbeResult(reachable: Boolean) = session.onProbeResult(reachable)

    override fun blockForOffline() = session.blockForOffline()

    override fun markDevTestsShown() = session.markDevTestsShown()

    override fun setSpeechLanguage(language: String) = session.setSpeechLanguage(language)

    override fun speak(text: String, language: String, explicit: Boolean) =
        session.speak(text, language, explicit)

    override fun playPhrase(text: String, language: String, onFailure: (Throwable) -> Unit) =
        session.playPhrase(text, language, onFailure)

    override fun settleReply() = session.settleReply()

    override fun showError(message: String) = session.showError(message)

    override fun clearAttachment() = session.clearAttachment()

    override fun loadAttachment(uri: Uri) = session.loadAttachment(uri)

    override fun openAttachment(activity: Activity, attachment: AttachmentMeta) =
        session.openAttachment(activity, attachment)
}

/** Every screen command the ViewModel owns. Host-only actions live in the route adapter. */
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

/** One settled reply kept on screen until the stored transcript catches up with it. */
private data class SettledReply(val text: String, val card: Card?, val ordinal: Int?)

/** Screen-only input that never belongs to the session. */
private data class ViewState(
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
    /** Staged hand-off text waiting for a conversation switch to finish loading its draft. */
    val stagedText: String? = null,
    val readScreenAvailable: Boolean = false,
    val readScreenConfirm: Boolean = false,
    val screenMessage: ReadScreenMessage? = null,
)

/**
 * Derives the conversation screen from the process-scoped session and the repository.
 *
 * Drafts are the only thing this ViewModel writes: the composer text is saved per conversation
 * through [ConversationRepository.saveDraft] and cleared when a send starts. Every turn command is
 * forwarded to the session, which keeps the turn, speech, capture, and outbox alive across screens.
 */
@HiltViewModel
internal class ConversationViewModel(
    private val session: ConversationSessionPort,
    private val repository: ConversationRepository,
    private val screenCapture: ScreenCaptureGateway = ScreenCaptureGateway.Unavailable,
    private val gateway: ConversationGateway = ConversationGateway.Noop,
    private val settings: ConversationSettings = ConversationSettings.Off,
) : ViewModel() {

    @Inject
    constructor(
        session: AssistantSession,
        repository: ConversationRepository,
        @ApplicationContext context: Context,
        gateway: ConversationGatewayImpl,
        settings: ConversationSettings,
    ) : this(
        session = AssistantSessionPort(session),
        repository = repository,
        screenCapture = AndroidScreenCaptureGateway(context),
        gateway = gateway,
        settings = settings,
    )

    private val viewState = MutableStateFlow(
        ViewState(
            // The session resolves the stored selection asynchronously; the first emission from
            // collectConversationChanges loads that thread's draft.
            conversationId = "",
            composerText = "",
            readScreenAvailable = screenCapture.isEnabled() && screenCapture.isConnected(),
        ),
    )

    private val greeting: Greeting = greetingFor(LocalTime.now().hour)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val conversation: SharedFlow<Conversation?> = session.state
        .map { it.conversationId }
        .distinctUntilChanged()
        .flatMapLatest { id ->
            if (id.isBlank()) repository.observeActive() else repository.observe(id)
        }
        .shareIn(viewModelScope, SharingStarted.Eagerly, replay = 1)

    /** The merged screen state. The initial value renders before the first repository read. */
    val state: StateFlow<ConversationScreenState> = combine(
        session.state,
        conversation,
        viewState,
        session.screenLabel,
    ) { ui, stored, view, screen -> buildState(ui, stored, view, screen) }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = buildState(
                session.state.value,
                null,
                viewState.value,
                session.screenLabel.value,
            ),
        )

    private var confirmationResult: ((Boolean) -> Unit)? = null

    private var draftJob: Job? = null

    private var entryApplied = false

    init {
        collectConversationChanges()
        collectSessionEvents()
        collectSettledReplies()
        refreshReadScreen()
    }

    // ------------------------------------------------------------------ entry

    /** Applies the host's one-shot entry: target thread, staged draft, and the dev panel. */
    fun applyEntry(entry: ConversationEntry) {
        // The first entry establishes the screen. Later intents may still carry staged content or
        // the developer panel, and those are applied again; a plain re-entry is a no-op.
        val staged = entry.stagedText != null || entry.stagedImages.isNotEmpty()
        if (entryApplied && !staged && !entry.devTests) return
        entryApplied = true
        val target = entry.conversationId?.takeIf { it.isNotBlank() }
        val switching = target != null && target != session.state.value.conversationId
        if (staged && switching) {
            // The switch loads the target's draft asynchronously; keep the hand-off until then.
            viewState.update { it.copy(stagedText = entry.stagedText, devPanel = false) }
            session.cancelDictation()
            session.setTextMode(true, animate = false)
            entry.stagedImages.firstOrNull()?.let { path ->
                session.loadAttachment(Uri.fromFile(File(path)))
            }
        } else if (staged) {
            stage(entry)
        }
        if (target != null) selectConversation(target)
        if (entry.devTests && !session.devTestsShown) {
            session.markDevTestsShown()
            viewState.update { it.copy(devPanel = true) }
        }
    }

    private fun selectConversation(id: String) {
        if (id == session.state.value.conversationId) return
        viewModelScope.launch {
            repository.saveDraft(viewState.value.conversationId, viewState.value.composerText)
            val selected = repository.select(id) ?: return@launch
            session.setActiveConversationId(selected.id)
        }
    }

    /**
     * A capture or share hand-off joins the composer; the user still taps Send. Only the first
     * staged image is attached: the old multi-image toast is deliberately dropped because a turn
     * stores one attachment.
     */
    private fun stage(entry: ConversationEntry) {
        viewState.update { it.copy(devPanel = false, stagedText = null) }
        session.cancelDictation()
        session.setTextMode(true, animate = false)
        val merged = entry.stagedText?.let { staged ->
            CaptureStaging.combineText(viewState.value.composerText, staged)
        }
        if (merged != null) setComposer(merged)
        entry.stagedImages.firstOrNull()?.let { path ->
            session.loadAttachment(Uri.fromFile(File(path)))
        }
    }

    // --------------------------------------------------------------- commands

    /** Single entry point for the actions adapter; keeps call sites one line long. */
    fun onCommand(command: ConversationCommand) {
        when (command) {
            is ConversationCommand.Send,
            is ConversationCommand.SetComposer,
            is ConversationCommand.ClearAttachment,
            ConversationCommand.StartDictation,
            ConversationCommand.StopDictation,
            -> onComposerCommand(command)

            is ConversationCommand.SetMode,
            ConversationCommand.Stop,
            ConversationCommand.CancelTurn,
            ConversationCommand.PauseResume,
            ConversationCommand.ToggleTextMode,
            ConversationCommand.StartListening,
            ConversationCommand.StopListening,
            ConversationCommand.EditAsText,
            ConversationCommand.OrbTap,
            ConversationCommand.NewConversation,
            ConversationCommand.ClearScreen,
            -> onTurnCommand(command)

            is ConversationCommand.Regenerate,
            is ConversationCommand.RetryQueued,
            is ConversationCommand.CancelQueued,
            is ConversationCommand.ToggleChip,
            is ConversationCommand.ToggleAttachment,
            -> onTranscriptCommand(command)

            is ConversationCommand.Confirm,
            ConversationCommand.DismissConfirmation,
            ConversationCommand.DismissDevPanel,
            is ConversationCommand.DevSpeak,
            is ConversationCommand.DevLoopback,
            -> onOverlayCommand(command)
        }
    }

    private fun onComposerCommand(command: ConversationCommand) {
        when (command) {
            is ConversationCommand.Send -> sendText(command.text)
            is ConversationCommand.SetComposer -> setComposer(command.text)
            ConversationCommand.ClearAttachment -> session.clearAttachment()
            ConversationCommand.StartDictation -> session.startDictation(viewState.value.composerText)
            ConversationCommand.StopDictation -> session.stopDictation()
            else -> Unit
        }
    }

    private fun onTurnCommand(command: ConversationCommand) {
        when (command) {
            is ConversationCommand.SetMode -> session.setTextMode(command.text, animate = true)
            ConversationCommand.Stop -> session.stopEverything()
            ConversationCommand.CancelTurn -> session.cancelVoiceTurn()
            ConversationCommand.PauseResume -> pauseResume()
            ConversationCommand.ToggleTextMode -> session.toggleTextMode()
            ConversationCommand.StartListening -> startListening()
            ConversationCommand.StopListening -> session.stopListening()
            ConversationCommand.EditAsText -> editAsText()
            ConversationCommand.OrbTap -> orbTap()
            ConversationCommand.NewConversation -> viewModelScope.launch { session.newConversation() }
            ConversationCommand.ClearScreen -> session.clearScreen()
            else -> Unit
        }
    }

    private fun onTranscriptCommand(command: ConversationCommand) {
        when (command) {
            is ConversationCommand.Regenerate -> regenerate(command.messageId)
            is ConversationCommand.RetryQueued -> session.retryQueued(command.requestId)
            is ConversationCommand.CancelQueued -> session.cancelQueued(command.requestId)
            is ConversationCommand.ToggleChip -> viewState.update { view ->
                view.copy(expandedChips = view.expandedChips.toggle(command.messageId))
            }

            is ConversationCommand.ToggleAttachment -> viewState.update { view ->
                view.copy(expandedAttachments = view.expandedAttachments.toggle(command.messageId))
            }

            else -> Unit
        }
    }

    private fun onOverlayCommand(command: ConversationCommand) {
        when (command) {
            is ConversationCommand.Confirm -> resolveConfirmation(command.allowed)
            ConversationCommand.DismissConfirmation -> resolveConfirmation(false)
            ConversationCommand.DismissDevPanel -> viewState.update { it.copy(devPanel = false) }
            is ConversationCommand.DevSpeak -> devSpeak(command.text, command.language)
            is ConversationCommand.DevLoopback -> devLoopback(command.phrase, command.language)
            else -> Unit
        }
    }

    // --------------------------------------------------------------- composer

    private fun sendText(text: String) {
        val trimmed = text.trim()
        if (!session.canSend(trimmed)) return
        val id = viewState.value.conversationId
        draftJob?.cancel()
        if (id.isNotBlank()) {
            viewModelScope.launch { repository.saveDraft(id, "") }
        }
        viewState.update { it.copy(composerText = "", streamCard = null, settled = null) }
        session.sendTyped(trimmed)
    }

    private fun setComposer(text: String) {
        if (viewState.value.composerText == text) return
        viewState.update { it.copy(composerText = text) }
        saveDraftSoon(viewState.value.conversationId, text)
    }

    /**
     * Writes the composer text after a short quiet period. A draft is UI state, so a keystroke
     * does not need its own database write; a switch or a send flushes immediately.
     */
    private fun saveDraftSoon(conversationId: String, text: String) {
        if (conversationId.isBlank()) return
        draftJob?.cancel()
        draftJob = viewModelScope.launch {
            delay(DRAFT_DEBOUNCE_MS)
            repository.saveDraft(conversationId, text)
        }
    }

    /** Swipe up and the mode switch share the session's quiet-turn rule. */
    fun toggleTextMode(): Boolean = session.toggleTextMode()

    // ------------------------------------------------------------------ turn

    private fun pauseResume() {
        when (session.state.value.assistantState) {
            AssistantState.PAUSED -> session.resumeListening()
            AssistantState.LISTENING, AssistantState.ARMED, AssistantState.CONNECTING ->
                session.pauseListening()

            else -> Unit
        }
    }

    private fun orbTap() {
        when (session.state.value.assistantState) {
            AssistantState.PAUSED -> session.resumeListening()
            AssistantState.LISTENING -> session.stopListening()
            AssistantState.ARMED, AssistantState.CONNECTING -> session.cancelVoiceTurn()
            AssistantState.SENDING, AssistantState.THINKING, AssistantState.SPEAKING -> {
                session.stopEverything()
                startListening()
            }

            else -> startListening()
        }
    }

    private fun startListening() {
        if (session.state.value.backendReachable == false) {
            session.blockForOffline()
            session.probe { reachable -> session.onProbeResult(reachable) }
            return
        }
        session.startListening()
    }

    /** "Edit as text": move the live transcript into the composer and end the voice turn. */
    private fun editAsText() {
        val current = session.state.value.assistantState
        val liveTurn = current == AssistantState.ARMED ||
            current == AssistantState.CONNECTING ||
            current == AssistantState.LISTENING ||
            current == AssistantState.PAUSED
        if (!liveTurn) return
        val transcript = session.state.value.partial.trim()
        session.cancelVoiceTurn()
        session.setTextMode(true, animate = true)
        if (transcript.isNotEmpty()) {
            setComposer(CaptureStaging.combineText(viewState.value.composerText, transcript))
        }
    }

    private fun regenerate(messageId: Long) {
        val current = conversation.replayCache.firstOrNull() ?: return
        val messages = current.takeIf { it.id == session.state.value.conversationId }?.messages
            ?.mapIndexed { index, stored -> storedMessage(index, stored) }
            ?: return
        session.regenerate(messageId, messages)
    }

    // --------------------------------------------------------------- overlays

    /** Called by the ConfirmationGate host while the screen is composed. */
    fun showConfirmation(request: ConfirmationRequest, onResult: (Boolean) -> Unit) {
        confirmationResult = onResult
        viewState.update { it.copy(confirmation = request) }
    }

    /** The gate's own timeout/detach path: resolve a denial if the sheet is still open. */
    fun dismissConfirmation() = resolveConfirmation(false)

    private fun resolveConfirmation(allowed: Boolean) {
        val result = confirmationResult
        confirmationResult = null
        viewState.update { it.copy(confirmation = null) }
        result?.invoke(allowed)
    }

    private fun devSpeak(text: String, language: String) {
        session.setSpeechLanguage(language)
        session.settleReply()
        session.speak(text, language, explicit = true)
    }

    private fun devLoopback(phrase: String, language: String) {
        session.setSpeechLanguage(language)
        startListening()
        viewModelScope.launch {
            delay(DEV_PHRASE_DELAY_MS)
            session.playPhrase(phrase, language) { failure ->
                session.showError(failure.message.orEmpty())
            }
            delay(DEV_STOP_DELAY_MS)
            if (session.listening) session.stopListening()
        }
    }

    // ---------------------------------------------------------------- host bits

    /** Applies the stored voice input mode; the route calls this once on entry. */
    fun applyAutoSend() {
        viewState.update { it.copy(autoSend = settings.autoSend()) }
    }

    /** One `/health` probe; the route repeats this every 15 s while the screen is visible. */
    fun probeBackend() = session.probe { reachable -> session.onProbeResult(reachable) }

    /** Mirrors the old startup error when no backend URL/token is saved. */
    fun showStartupError(message: String) {
        if (!session.isConfigured) session.showError(message)
    }

    /**
     * Resume work: retry the queue immediately, re-check screen awareness, then pull newer remote
     * snapshots and refresh the transcript when anything merged.
     */
    fun onScreenResumed() {
        gateway.retryOutbox()
        refreshReadScreen()
        viewModelScope.launch {
            if (gateway.pullRemote()) refreshTranscript()
        }
    }

    /** Reports the conversation on screen to the notification and outbox services. */
    fun onScreenVisibility(conversationId: String?) = gateway.setVisible(conversationId)

    /**
     * Re-reads the transcript after a remote pull. The repository has no public invalidate, so a
     * re-select of the same conversation is the seam that makes every `observe` flow re-emit.
     * A reply in flight keeps ownership of its bubble, exactly like the old resume pull.
     */
    fun refreshTranscript() {
        if (session.replyAwaiting) return
        viewModelScope.launch {
            val id = session.state.value.conversationId
            if (id.isNotBlank()) repository.select(id)
        }
    }

    // ------------------------------------------------------------ screen text

    /** Recomputes the action's availability; also drops a stale capture when the opt-in is off. */
    fun refreshReadScreen() {
        val enabled = screenCapture.isEnabled()
        val available = enabled && screenCapture.isConnected()
        if (!enabled && session.screenLabel.value != null) session.clearScreen()
        viewState.update {
            if (it.readScreenAvailable == available) it else it.copy(readScreenAvailable = available)
        }
    }

    /** The Read screen tap: availability first, then busy, then the ask-every-time gate. */
    fun readScreen() {
        if (!screenCapture.isEnabled() || !screenCapture.isConnected()) {
            viewState.update { it.copy(screenMessage = ReadScreenMessage(ReadScreenHint.OFF)) }
            refreshReadScreen()
            return
        }
        if (session.busy) {
            viewState.update { it.copy(screenMessage = ReadScreenMessage(ReadScreenHint.BUSY)) }
            return
        }
        if (!screenCapture.askEveryTime()) {
            captureScreen()
            return
        }
        viewState.update { it.copy(readScreenConfirm = true) }
    }

    fun confirmReadScreen() {
        if (!viewState.value.readScreenConfirm) return
        viewState.update { it.copy(readScreenConfirm = false) }
        captureScreen()
    }

    fun dismissReadScreen() = viewState.update { it.copy(readScreenConfirm = false) }

    /** Accessibility traversal can block briefly, so the gateway moves it to IO. */
    private fun captureScreen() {
        viewState.update { it.copy(screenMessage = ReadScreenMessage(ReadScreenHint.READING)) }
        viewModelScope.launch {
            val result = screenCapture.capture()
            when (result.status) {
                ScreenCaptureStatus.CAPTURED -> {
                    val attached = session.attachScreen(result)
                    viewState.update {
                        it.copy(
                            screenMessage = if (attached) {
                                ReadScreenMessage(ReadScreenHint.ATTACHED, result.appLabel)
                            } else {
                                ReadScreenMessage(ReadScreenHint.BUSY)
                            },
                        )
                    }
                }

                ScreenCaptureStatus.BLOCKED -> viewState.update {
                    it.copy(
                        screenMessage = ReadScreenMessage(
                            ReadScreenHint.BLOCKED,
                            result.appLabel.ifBlank { result.packageName },
                        ),
                    )
                }

                ScreenCaptureStatus.OWN_APP -> viewState.update {
                    it.copy(screenMessage = ReadScreenMessage(ReadScreenHint.OWN_APP))
                }

                ScreenCaptureStatus.EMPTY -> viewState.update {
                    it.copy(screenMessage = ReadScreenMessage(ReadScreenHint.EMPTY))
                }
            }
        }
    }

    fun chooseAttachment(launch: (Array<String>) -> Unit) = session.chooseAttachment(launch)

    fun loadAttachment(uri: Uri) = session.loadAttachment(uri)

    fun openAttachment(activity: Activity, attachment: AttachmentMeta) =
        session.openAttachment(activity, attachment)

    /** Plain text for ACTION_SEND, or null while the conversation has nothing to share. */
    fun sharePayload(): SharePayload? {
        val id = session.state.value.conversationId
        val stored = conversation.replayCache.firstOrNull()?.takeIf { it.id == id } ?: return null
        val title = ConversationListModel.resolveTitle(stored.title, stored.titleOverride)
        return SharePayload(
            title = title,
            text = ConversationExport.build(title, stored.updatedAt, stored.messages),
        )
    }

    // --------------------------------------------------------------- observers

    private fun collectConversationChanges() {
        viewModelScope.launch {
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
                streamCard = null,
                streamOrdinal = null,
                settled = null,
                expandedChips = emptySet(),
                expandedAttachments = emptySet(),
            )
        }
    }

    private fun collectSessionEvents() {
        viewModelScope.launch {
            session.events.collect { event -> onSessionEvent(event) }
        }
    }

    private fun onSessionEvent(event: ConversationUiEvent) {
        when (event) {
            is ConversationUiEvent.TranscriptCardEvent ->
                viewState.update { it.copy(streamCard = event.card) }

            ConversationUiEvent.ReplyStarted, is ConversationUiEvent.RegenerateStarted ->
                viewState.update {
                    it.copy(
                        streamCard = null,
                        streamOrdinal = session.state.value.streamingTargetOrdinal,
                        settled = null,
                    )
                }

            is ConversationUiEvent.ReplyDelta -> viewState.update {
                it.copy(streamOrdinal = session.state.value.streamingTargetOrdinal)
            }

            is ConversationUiEvent.ReplyFinished -> settle(event.text)
            is ConversationUiEvent.ReplySettled -> settle(event.text)
            is ConversationUiEvent.DictationPartial -> setComposer(event.merged)
            is ConversationUiEvent.DictationFinished -> event.merged?.let(::setComposer)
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
                streamCard = null,
                settled = if (text.isBlank()) {
                    null
                } else {
                    SettledReply(text = text, card = view.streamCard, ordinal = view.streamOrdinal)
                },
            )
        }
    }

    /** Drops the settled overlay once the store holds the same reply, so nothing renders twice. */
    private fun collectSettledReplies() {
        viewModelScope.launch {
            conversation.collect { stored ->
                val settled = viewState.value.settled ?: return@collect
                if (storedReflects(stored, settled)) {
                    viewState.update { it.copy(settled = null) }
                }
            }
        }
    }

    // ------------------------------------------------------------------ state

    private fun buildState(
        ui: AssistantUiState,
        stored: Conversation?,
        view: ViewState,
        screenLabel: String?,
    ): ConversationScreenState {
        val conversation = stored?.takeIf { it.id == ui.conversationId }
        val rows = storedRows(conversation?.messages.orEmpty())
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
            confirmation = view.confirmation,
            devPanel = view.devPanel,
            autoSend = view.autoSend,
            level = view.level,
            greeting = greeting,
        )
    }

    private companion object {
        const val DEV_PHRASE_DELAY_MS = 1_500L
        const val DEV_STOP_DELAY_MS = 5_500L
    }
}

/** 5..11 morning, 12..17 afternoon, otherwise evening, matching the old greeting. */
internal fun greetingFor(hour: Int): Greeting = when (hour) {
    in 5..11 -> Greeting.MORNING
    in 12..17 -> Greeting.AFTERNOON
    else -> Greeting.EVENING
}

/** Membership swap for a row's expanded flag. */
private fun Set<Long>.toggle(id: Long): Set<Long> =
    if (contains(id)) this - id else this + id

/** Rebuilds the in-memory [Message] shape regenerate expects from the stored transcript. */
private fun storedMessage(index: Int, stored: StoredMessage): Message = Message(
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

/** True when the stored transcript already contains this settled reply. */
private fun storedReflects(conversation: Conversation?, settled: SettledReply): Boolean {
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
