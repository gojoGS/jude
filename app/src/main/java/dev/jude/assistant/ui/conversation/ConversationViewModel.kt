package dev.jude.assistant.ui.conversation

import android.app.Activity
import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.jude.assistant.actions.ActionEventSource
import dev.jude.assistant.actions.ConfirmationRequest
import dev.jude.assistant.capture.CaptureStaging
import dev.jude.assistant.capture.ScreenTileHandoff
import dev.jude.assistant.conversation.AssistantState
import dev.jude.assistant.conversation.AttachmentMeta
import dev.jude.assistant.conversation.Conversation
import dev.jude.assistant.conversation.ConversationExport
import dev.jude.assistant.conversation.ConversationListModel
import dev.jude.assistant.data.ConversationRepository
import dev.jude.assistant.data.ConversationSettings
import dev.jude.assistant.session.AssistantSession
import dev.jude.assistant.ui.conversations.KnowledgeGateway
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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** How long the composer waits after a keystroke before the draft is written. */
private const val DRAFT_DEBOUNCE_MS = 300L

/**
 * Derives the conversation screen from the process-scoped session and the repository.
 *
 * Drafts are the only thing this ViewModel writes: the composer text is saved per conversation
 * through [ConversationRepository.saveDraft] and cleared when a send starts. Every turn command is
 * forwarded to the session, which keeps the turn, speech, capture, and outbox alive across screens.
 *
 * The class is the coordinator, not the whole screen. The session port lives in
 * `ConversationSessionPort.kt`, the command vocabulary in `ConversationCommand.kt`, the state fold
 * in `ConversationScreenMapping.kt`, the flow subscriptions in `ConversationBridge.kt`, and the
 * Read screen flow in `ReadScreenController.kt`.
 */
@HiltViewModel
internal class ConversationViewModel(
    private val session: ConversationSessionPort,
    private val repository: ConversationRepository,
    private val screenCapture: ScreenCaptureGateway = ScreenCaptureGateway.Unavailable,
    private val gateway: ConversationGateway = ConversationGateway.Noop,
    private val settings: ConversationSettings = ConversationSettings.Off,
    /** Proof of concept: the screenshot read path, independent of the accessibility grant. */
    private val screenshotCapture: ScreenshotCaptureGateway = ScreenshotCaptureGateway.Noop,
    /** Opens the system camera; the result is staged in the composer. */
    private val photoCapture: PhotoCaptureGateway = PhotoCaptureGateway.Noop,
    /** Accepts one queued memory suggestion; the screen's chip supplies the text to keep. */
    private val acceptSuggestion: suspend (Long) -> Result<Unit> = {
        Result.failure(IllegalStateException("not paired"))
    },
) : ViewModel() {

    @Inject
    constructor(
        session: AssistantSession,
        repository: ConversationRepository,
        @ApplicationContext context: Context,
        gateway: ConversationGatewayImpl,
        settings: ConversationSettings,
        knowledge: KnowledgeGateway,
    ) : this(
        session = AssistantSessionPort(session),
        repository = repository,
        screenCapture = AndroidScreenCaptureGateway(context),
        screenshotCapture = AndroidScreenshotCaptureGateway(context),
        photoCapture = AndroidPhotoCaptureGateway(context),
        gateway = gateway,
        settings = settings,
        acceptSuggestion = { id -> knowledge.acceptSuggestion(id, null) },
    )

    private val viewState = MutableStateFlow(
        ViewState(
            // The session resolves the stored selection asynchronously; the first emission from
            // the bridge loads that thread's draft.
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
    ) { ui, stored, view, screen ->
        conversationScreenState(ui, stored, view, screen, greeting)
    }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = conversationScreenState(
                session.state.value,
                null,
                viewState.value,
                session.screenLabel.value,
                greeting,
            ),
        )

    private val captureController = ReadScreenController(
        session = session,
        screenCapture = screenCapture,
        viewState = viewState,
        scope = viewModelScope,
    )

    private val bridge = ConversationBridge(
        session = session,
        repository = repository,
        conversation = conversation,
        viewState = viewState,
        scope = viewModelScope,
        onComposerText = ::setComposer,
    )

    private var confirmationResult: ((Boolean) -> Unit)? = null

    private var draftJob: Job? = null

    private var entryApplied = false

    init {
        bridge.start()
        captureController.refresh()
    }

    override fun onCleared() {
        bridge.stopActionChips()
        super.onCleared()
    }
    fun startActionChips(events: ActionEventSource? = null) = bridge.startActionChips(events)
    fun stopActionChips() = bridge.stopActionChips()
    // ------------------------------------------------------------------ entry

    /**
     * Claims a screenshot whose launch intent did not survive the return from the captured app.
     * The normal hand-off wins when it already attached something.
     */
    fun applyPendingCapture() {
        val staged = CaptureStaging.takePending() ?: return
        if (session.state.value.attachment != null) return
        applyEntry(
            ConversationEntry(
                stagedText = staged.text.ifEmpty { null },
                stagedImages = staged.imagePaths,
            ),
        )
    }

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
            ConversationCommand.TakePhoto,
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
            ConversationCommand.TakePhoto -> photoCapture.start()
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

    /**
     * One tap on the live suggestion chip. The chip shows saving at once; success writes the
     * remembered wording into the transcript and the chip stays remembered, while a failure keeps
     * the chip and says so instead of pretending the fact was stored.
     */
    fun acceptMemorySuggestion(id: Long, rememberedText: String) {
        val chip = viewState.value.suggestion
            ?.takeIf { it.id == id && it.phase != SuggestionPhase.SAVING }
            ?: return
        viewState.update { it.copy(suggestion = chip.copy(phase = SuggestionPhase.SAVING)) }
        val conversationId = viewState.value.conversationId
        viewModelScope.launch {
            val accepted = acceptSuggestion(id)
            if (accepted.isSuccess) {
                rememberSuggestion(id, rememberedText, conversationId)
            } else {
                updateSuggestion(id) { it.copy(phase = SuggestionPhase.FAILED) }
            }
        }
    }

    /** Persists the remembered chip once, then shows it as saved. */
    private suspend fun rememberSuggestion(id: Long, text: String, conversationId: String) {
        if (conversationId.isNotBlank()) {
            runCatching {
                repository.push(
                    repository.appendChip(conversationId, text, ok = true, detailJson = null),
                )
            }
        }
        updateSuggestion(id) { it.copy(phase = SuggestionPhase.REMEMBERED, storedText = text) }
    }

    /** Changes the chip only while it is still the one on screen; a switch drops it first. */
    private fun updateSuggestion(id: Long, change: (SuggestionChip) -> SuggestionChip) {
        viewState.update { view ->
            val chip = view.suggestion?.takeIf { it.id == id } ?: return@update view
            view.copy(suggestion = change(chip))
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
     * Resume work: adopt a pairing changed in Settings, retry the queue immediately, re-check
     * screen awareness, then pull newer remote snapshots and refresh the transcript when anything
     * merged.
     *
     * Settings is the only place the endpoint changes. The session is process-scoped, so without
     * this swap its clients keep the previous pairing until the app restarts.
     */
    fun onScreenResumed() {
        if (session.refreshEnginesIfEndpointChanged()) {
            session.clearReachability()
            probeBackend()
        }
        gateway.retryOutbox()
        refreshReadScreen()
        // A Quick Settings tile captured another app before Jude came forward; the host claimed
        // that launch, so this is the one place it is handed to the read-screen gate.
        ScreenTileHandoff.consume()?.let(captureController::acceptStaged)
        viewModelScope.launch {
            if (gateway.pullRemote()) refreshTranscript()
        }
    }

    /** Reports the conversation on screen to the notification and outbox services. */
    fun onScreenVisibility(conversationId: String?) {
        gateway.setVisible(conversationId)
        session.setConversationVisible(conversationId != null)
    }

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
    fun refreshReadScreen() = captureController.refresh()

    /** The Read screen tap: availability first, then busy, then the ask-every-time gate. */
    fun readScreen() = captureController.read()

    /**
     * Proof of concept: opens the system consent sheet for one screenshot. The person can pick
     * "a single app", which keeps capturing that app while Jude is full-screen.
     */
    fun readScreenScreenshot() = screenshotCapture.start()

    fun confirmReadScreen() = captureController.confirm()

    fun dismissReadScreen() = captureController.dismiss()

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

    private companion object {
        const val DEV_PHRASE_DELAY_MS = 1_500L
        const val DEV_STOP_DELAY_MS = 5_500L
    }
}
