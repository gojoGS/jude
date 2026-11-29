package dev.jude.assistant

import android.app.Activity
import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Base64
import androidx.lifecycle.AndroidViewModel
import java.util.Locale
import java.util.UUID
import dev.jude.contracts.Card


/**
 * Retains everything a conversation turn needs across a configuration change.
 *
 * The activity owns only what is drawn: presenters, views, the confirmation sheet, gestures, and
 * the gesture-related flags. This holder owns the turn itself, the speech queue, capture, the
 * pending attachment, the backend clients, and the conversation ids, so a rotation can never
 * cancel a reply or bump its generation. It renders through [ConversationUi]; with no screen
 * attached, events still update [ConversationState] and the next screen draws that state.
 *
 * It is an [AndroidViewModel] because view models already survive rotation and are cleared when
 * the activity really finishes; using one needs no new dependency (appcompat pulls it in).
 * [ConversationSaved] covers process death, where no turn can survive.
 */
internal class ConversationHolder(application: Application) : AndroidViewModel(application) {

    private val context: Context = application.applicationContext
    private val handler = Handler(Looper.getMainLooper())

    var connection: BackendConnection = BackendConfig(context).connection
        private set

    private var tokens = TokenProvider(connection)
    private var backend = JudeBackend(connection) {
        TurnContextBuilder.build(context, screenValues())
    }

    /**
     * The one on-demand screen read, held only in memory. [screenInTurn] records that a turn has
     * been given it, so an interrupt ends the capture instead of leaving it attached.
     */
    @Volatile
    private var attachedScreen: ScreenCaptureResult? = null
    private var screenInTurn = false

    val state = ConversationState(ConversationStore.active(context).id)

    /** True until the first screen had its chance to apply a process-death bundle. */
    var fresh = true
        private set

    private var cleared = false

    /** Set while the system microphone prompt is open, so the grant resumes the right action. */
    var wantsDictation = false

    /** Assistant bubble being rewritten by regenerate; consumed by the next turn start. */
    private var replaceMessageId: Long? = null

    /** Card for the reply in flight, persisted with its text and cleared on the next turn. */
    private var replyCard: Card? = null

    private val speech: SpeechQueue = SpeechQueue(
        context,
        tokens = { tokens },
        tts = SonioxTtsEngine(),
        callbacks = object : SpeechQueue.Callbacks {
            override fun isListening(): Boolean = voiceCtl.listening

            override fun isReplyComplete(): Boolean = reply.complete

            override fun currentState(): AssistantState = state.assistantState

            override fun onState(state: AssistantState) = applyState(state)

            override fun onError(message: String) = showError(message)
        },
    )

    private val voiceCtl: VoiceTurnController = VoiceTurnController(
        context,
        tokens = { tokens },
        callbacks = object : VoiceTurnController.Callbacks {
            override fun onState(state: AssistantState) = applyState(state)

            override fun onLevel(level: Float) {
                state.emit(ConversationUiEvent.Level(level))
            }

            override fun onPartial(text: String) = state.setPartial(text)

            override fun onDictationPartial(text: String) {
                val merged = voiceCtl.mergeDictation(text.trim())
                state.emit(ConversationUiEvent.DictationPartial(merged))
            }

            override fun onSegment(text: String, language: String) = onVoiceSegment(text, language)

            override fun onDictationFinished(merged: String?) {
                state.emit(ConversationUiEvent.DictationFinished(merged))
            }

            override fun onDictationUi(active: Boolean) {
                state.emit(ConversationUiEvent.DictationUi(active))
            }

            override fun onDictationFinishingUi() {
                state.emit(ConversationUiEvent.DictationFinishing)
            }

            override fun onTranscribing() =
                state.setBusy(text(R.string.conversation_status_transcribing))

            override fun onNoSpeech() =
                state.showNotice(text(R.string.conversation_hint_nothing_heard))

            override fun onError(message: String) = showError(message)

            override fun isReplyBusy(): Boolean = reply.awaiting || speech.active
        },
    )

    private val attachments: AttachmentFlow = AttachmentFlow(
        context,
        backend = { backend },
        callbacks = object : AttachmentFlow.Callbacks {
            override fun onPendingChanged() {
                state.emit(ConversationUiEvent.PendingAttachmentChanged)
            }

            override fun onError(message: String) = showError(message)
        },
    )

    private val reply: ReplyTurn = ReplyTurn(
        backend = { backend },
        callbacks = object : ReplyTurn.Callbacks {
            override fun conversationId(): String = state.activeConversationId

            override fun isActive(): Boolean = !cleared

            override fun onTurnStarted(language: String) {
                speech.replyLanguage = language
                speech.resetBuffer()
                replyCard = null
                state.beginReply(replaceMessageId)
                replaceMessageId = null
            }

            override fun onState(state: AssistantState) = applyState(state)

            override fun onDelta(delta: String, text: String) {
                speech.appendReply(delta)
                state.appendReply(text)
            }

            override fun onCard(card: Card) {
                replyCard = card
                state.emit(ConversationUiEvent.TranscriptCardEvent(card))
            }

            override fun onActionLog(tool: String, summary: String, ok: Boolean) {
                // A Google write never runs a phone tool, so this is its only audit trail.
                EventLog.addAction(context, tool, ok, summary)
            }

            override fun onFinished(text: String) = finishReply(text)

            override fun onCancelled(text: String) {
                speech.cancel()
                finishReply(text)
                clearScreen()
                if (state.assistantState != AssistantState.LISTENING) {
                    applyState(AssistantState.IDLE)
                }
            }

            override fun onTool(name: String, running: Boolean) = onToolStatus(name, running)

            override fun onUsage(usage: TurnUsage) {
                if (!usage.isEmpty()) {
                    ConversationStore.addUsage(context, reply.conversationId, usage)
                }
            }

            override fun onNotice(text: String) {
                state.emit(ConversationUiEvent.TranscriptNotice(text))
                // Persist like an action badge, so the reset survives a restart and is never spoken.
                push(ConversationStore.appendChip(context, reply.conversationId, text, true, null))
            }

            override fun onRecall(
                conversationId: String,
                title: String,
                updatedAt: Long,
                snippet: String,
            ) {
                val chip = ActionCopy.recallChip(conversationId, title, updatedAt)
                state.emit(ConversationUiEvent.TranscriptChip(chip))
                push(
                    ConversationStore.appendChip(
                        context,
                        reply.conversationId,
                        chip.text,
                        chip.ok,
                        null,
                        conversationId,
                    ),
                )
            }

            override fun onError(message: String) = showError(message)

            override fun onUnreachable(
                requestId: String?,
                userText: String,
                language: String,
                attachment: ChatAttachment?,
            ): Boolean {
                if (requestId == null) return false
                // Screen text never enters the outbox: it dies with the live turn.
                if (screenInTurn) clearScreen()
                // Base64 decoding and the file write are too big for the main thread.
                val conversationId = reply.conversationId
                state.setState(AssistantState.IDLE)
                Thread {
                    val outcome = queueTurn(conversationId, requestId, userText, language, attachment)
                    handler.post { onQueued(outcome, requestId, conversationId) }
                }.start()
                return true
            }

            override fun storeAttachmentId(conversationId: String, id: String): Conversation? =
                ConversationStore.setAttachmentId(context, conversationId, id)

            override fun onAttachmentUploaded(attachment: ChatAttachment, conversationId: String) {
                if (conversationId == state.activeConversationId) {
                    state.emit(ConversationUiEvent.AttachmentUploaded(attachment.toMeta()))
                }
            }

            override fun storeAssistant(
                conversationId: String,
                text: String,
                usage: TurnUsage?,
            ): Conversation? =
                ConversationStore.upsertAssistant(context, conversationId, text, usage, replyCard)

            override fun push(conversation: Conversation?) =
                this@ConversationHolder.push(conversation)
        },
        post = { runnable -> handler.post(runnable) },
    )

    // ------------------------------------------------------------- lifecycle

    /**
     * Hands the screen to the holder. Replays the current state so a rotated screen shows the
     * streaming reply, live partial, status and mode that were on the old one.
     */
    fun attach(ui: ConversationUi) {
        state.attach(ui)
        if (attachments.pending != null) {
            state.emit(ConversationUiEvent.PendingAttachmentChanged)
        }
    }

    fun detach(ui: ConversationUi) {
        state.detach(ui)
    }

    /** Applies a process-death bundle once; a rotation keeps the live holder and ignores it. */
    fun restoreIfFresh(saved: ConversationSaved?) {
        if (!fresh) return
        fresh = false
        if (saved == null) return
        val conversationId = saved.activeConversationId
            ?.takeIf { ConversationStore.snapshot(context, it) != null }
        val restored = if (conversationId == null) {
            saved
        } else {
            saved.copy(activeConversationId = conversationId)
        }
        state.restore(restored)
        attachments.restore(saved.attachment)
    }

    fun save(): ConversationSaved = ConversationSaved(
        activeConversationId = state.activeConversationId,
        assistantState = state.assistantState,
        partial = state.partial,
        busyStatus = state.busyStatus,
        textMode = state.textMode,
        devTestsShown = state.devTestsShown,
        backendReachable = state.backendReachable,
        offlineBlocked = state.offlineBlocked,
        error = state.error,
        notice = state.notice,
        attachment = attachments.pending?.toMeta(),
    )

    override fun onCleared() {
        cleared = true
        attachedScreen = null
        screenInTurn = false
        voiceCtl.dispose()
        speech.dispose()
        reply.dispose()
        handler.removeCallbacksAndMessages(null)
        super.onCleared()
    }

    // ---------------------------------------------------------------- state

    val busy: Boolean
        get() = voiceCtl.active || reply.awaiting || speech.active || speech.hasPending

    val replyAwaiting: Boolean get() = reply.awaiting

    /** Conversation that owns the streaming reply, even if the screen switched away. */
    val replyConversationId: String get() = reply.conversationId

    val listening: Boolean get() = voiceCtl.listening

    val dictating: Boolean get() = voiceCtl.dictating

    val speaking: Boolean get() = speech.active

    val isConfigured: Boolean get() = backend.isConfigured

    val devTestsShown: Boolean get() = state.devTestsShown

    val pendingAttachment: ChatAttachment? get() = attachments.pending

    /**
     * Attaches a screen read to the next turn. The text stays in memory until that turn ends or the
     * user dismisses the banner; it never reaches a store, draft, outbox entry, or event log.
     */
    fun attachScreen(capture: ScreenCaptureResult): Boolean {
        if (!capture.hasText) return false
        attachedScreen = capture
        screenInTurn = false
        state.setScreen(capture.appLabel)
        return true
    }

    /** The banner's Stop action and every turn/error path that ends a capture. */
    fun clearScreen() {
        attachedScreen = null
        screenInTurn = false
        state.clearScreen()
    }

    /** Read by the backend's off-main context builder on the turn that consumes the capture. */
    private fun screenValues(): TurnContextBuilder.ScreenValues? =
        attachedScreen?.takeIf { screenInTurn && it.hasText }?.let { capture ->
            TurnContextBuilder.ScreenValues(
                appLabel = capture.appLabel,
                packageName = capture.packageName,
                text = capture.text,
            )
        }

    /** The stored transcript the screen should draw right now. */
    fun conversation(): Conversation {
        ConversationStore.snapshot(context, state.activeConversationId)?.let { return it }
        val active = ConversationStore.active(context)
        state.setActiveConversationId(active.id)
        return active
    }

    fun markDevTestsShown() = state.markDevTestsShown()

    fun setActiveConversationId(id: String) = state.setActiveConversationId(id)

    fun setTextMode(text: Boolean, animate: Boolean = true) = state.setTextMode(text, animate)

    /** Swipes and the composer toggle: only a quiet conversation may swap modes. */
    fun toggleTextMode(): Boolean {
        if (state.assistantState != AssistantState.IDLE &&
            state.assistantState != AssistantState.ERROR
        ) {
            return false
        }
        if (busy) return false
        state.setTextMode(!state.textMode)
        return true
    }

    fun setBusy(label: String) = state.setBusy(label)

    fun setIdle() = applyState(AssistantState.IDLE)

    fun clearReachability() = state.clearReachable()

    /** Returning from Settings with readback off: stop the sentence that is already playing. */
    fun stopSpeech() = speech.cancel()

    // ------------------------------------------------------------ developer tests

    fun setSpeechLanguage(language: String) {
        speech.replyLanguage = language
    }

    /** Developer tests bypass the readback setting on purpose. */
    fun speak(text: String, language: String, explicit: Boolean) =
        speech.enqueue(text, language, explicit)

    /** Plays a phrase without touching conversation state, so STT can listen to it. */
    fun playPhrase(text: String, language: String, onFailure: (Throwable) -> Unit) =
        speech.playPhrase(text, language, onFailure)

    fun settleReply() = reply.settle()

    fun showError(message: String, offline: Boolean = false) {
        voiceCtl.abort()
        reply.settle()
        speech.cancel()
        if (screenInTurn) clearScreen()
        state.showError(message, offline)
    }

    fun onProbeResult(reachable: Boolean) {
        val changed = state.backendReachable != reachable
        state.setReachable(reachable)
        if (changed) {
            EventLog.add(if (reachable) "Backend reachable" else "Backend unreachable")
        }
        when {
            state.assistantState == AssistantState.IDLE && changed ->
                applyState(AssistantState.IDLE)
            reachable && state.offlineBlocked && state.assistantState == AssistantState.ERROR ->
                applyState(AssistantState.IDLE)
        }
    }

    fun probe(onResult: (Boolean) -> Unit) {
        backend.probe { reachable -> handler.post { onResult(reachable) } }
    }

    // --------------------------------------------------------------- engines

    /**
     * Settings is the only place the endpoint changes. Rebuild the clients on return instead of
     * waiting for a process restart, but never while a turn or reply is in flight.
     *
     * Returns true when the clients were rebuilt, so the screen can reset the reachability hint.
     */
    fun refreshEnginesIfEndpointChanged(): Boolean {
        val updated = BackendConfig(context).connection
        if (updated == connection) return false
        if (busy) return false
        tokens = TokenProvider(updated)
        backend = JudeBackend(updated) { TurnContextBuilder.build(context, screenValues()) }
        connection = updated
        return true
    }

    // -------------------------------------------------------------- listening

    /** The offline pre-check, before capture exists: same copy and probe retry as before. */
    fun blockForOffline() {
        EventLog.add("Voice turn blocked: backend unreachable")
        showError(text(R.string.conversation_error_laptop_offline_type), offline = true)
    }

    fun startListening() {
        stopEverything(setIdle = false)
        // Capture starts now, before any key fetch or socket: the pre-roll covers both.
        voiceCtl.startTurn()
    }

    fun stopListening() = voiceCtl.stopListening()

    fun resumeListening() = voiceCtl.resumeListening()

    fun pauseListening() = voiceCtl.pauseListening()

    fun cancelVoiceTurn() = voiceCtl.cancelTurn()

    // -------------------------------------------------------------- composer

    fun startDictation(base: String) {
        stopEverything()
        voiceCtl.startDictation(base)
    }

    fun stopDictation() = voiceCtl.stopDictation()

    fun cancelDictation() = voiceCtl.cancelDictation()

    fun onPauseCapture() = voiceCtl.onPauseCapture()

    fun canSend(text: String): Boolean = text.isNotBlank() || attachments.pending != null

    /**
     * Long-press on an assistant bubble: resend the user turn that produced it and stream the
     * replacement into the same bubble. Returns false when the turn cannot be recovered or the
     * phone is busy.
     */
    fun regenerate(assistantId: Long, messages: List<Message>): Boolean {
        if (busy) return false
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
        voiceCtl.cancelDictation()
        speech.cancel()
        replaceMessageId = assistantId
        // Regenerating an old turn is not a new screen question; never leak a pending capture into it.
        screenInTurn = false
        reply.start(
            target.userText,
            typedLanguage(),
            attachment,
            replaceOrdinal = target.assistantOrdinalFromEnd,
        )
        return true
    }

    fun sendTypedMessage(text: String) {
        val attachment = attachments.pending
        voiceCtl.cancelDictation()
        // A typed turn interrupts an in-flight voice turn or spoken reply, like tapping the orb.
        if (voiceCtl.listening || reply.awaiting || speech.active || speech.hasPending) {
            stopEverything(setIdle = false)
        }
        val meta = attachment?.toMeta()
        val requestId = UUID.randomUUID().toString()
        state.emit(ConversationUiEvent.UserTurn(text, meta, requestId))
        push(
            ConversationStore.appendUser(
                context,
                state.activeConversationId,
                text,
                meta,
                requestId,
            ),
        )
        clearAttachment()
        screenInTurn = attachedScreen != null
        reply.start(text, typedLanguage(), attachment, requestId = requestId)
    }

    /**
     * Typed messages have no STT language identification. The same hint pins the reply language
     * and picks the TTS voice: only English and Hungarian are supported, so any other system
     * locale falls back to English. Hungarian typing on an English phone reads back in English.
     */
    private fun typedLanguage(): String {
        val language = Locale.getDefault().language
        return if (language == "en" || language == "hu") language else "en"
    }

    // ----------------------------------------------------------- conversations

    /**
     * Swiping left: reuse an untouched thread, otherwise mint an id the backend has never seen.
     * A composer draft counts as touched, so the text stays behind as a draft on the old thread.
     */
    fun newConversation(): Conversation {
        reply.invalidate()
        voiceCtl.cancelDictation()
        stopEverything()
        clearScreen()
        val current = ConversationStore.active(context)
        if (current.messages.isEmpty() && !ConversationDrafts.hasDraft(context, current.id)) {
            // The current thread is already the new one: the composer text and a staged
            // attachment still belong to it.
            state.setActiveConversationId(current.id)
            reply.clearText()
            return current
        }
        clearAttachment()
        val conversation = ConversationStore.create(context)
        state.setActiveConversationId(conversation.id)
        reply.clearText()
        return conversation
    }

    /** Switches to a stored conversation chosen on the list screen; null when nothing changed. */
    fun selectConversation(id: String): Conversation? {
        if (id == state.activeConversationId) return null
        val conversation = ConversationStore.list(context).firstOrNull { it.id == id } ?: return null
        reply.invalidate()
        voiceCtl.cancelDictation()
        stopEverything()
        clearScreen()
        clearAttachment()
        ConversationStore.select(context, id)
        state.setActiveConversationId(id)
        reply.clearText()
        return conversation
    }

    /** A selection made on the conversation list applies as soon as the screen is back. */
    fun syncActiveFromStore(): Conversation? {
        val stored = ConversationStore.activeId(context)
        if (stored == state.activeConversationId) return null
        return selectConversation(stored)
    }

    // ------------------------------------------------------------ attachments

    fun chooseAttachment(launch: (Array<String>) -> Unit) = attachments.choose(launch)

    fun loadAttachment(uri: Uri) = attachments.load(uri)

    fun openAttachment(activity: Activity, attachment: AttachmentMeta) =
        attachments.open(activity, attachment)

    fun clearAttachment() = attachments.clear()

    // ----------------------------------------------------------- reply/turn

    private fun onVoiceSegment(text: String, language: String) {
        val attachment = attachments.pending
        val meta = attachment?.toMeta()
        val requestId = UUID.randomUUID().toString()
        state.emit(ConversationUiEvent.UserTurn(text, meta, requestId))
        push(
            ConversationStore.appendUser(
                context,
                state.activeConversationId,
                text,
                meta,
                requestId,
            ),
        )
        clearAttachment()
        screenInTurn = attachedScreen != null
        reply.start(text, language, attachment, requestId = requestId)
    }

    // --------------------------------------------------------------- outbox

    private enum class QueueOutcome { QUEUED, FULL, ATTACHMENT_FAILED }

    /**
     * Copies a turn into the outbox. Runs off the main thread: an attachment can be several
     * megabytes of Base64. The stored entry keeps the request id the live send already used.
     */
    private fun queueTurn(
        conversationId: String,
        requestId: String,
        userText: String,
        language: String,
        attachment: ChatAttachment?,
    ): QueueOutcome {
        var bytes: ByteArray? = null
        if (attachment != null) {
            if (attachment.base64.isBlank()) return QueueOutcome.ATTACHMENT_FAILED
            bytes = runCatching { Base64.decode(attachment.base64, Base64.NO_WRAP) }.getOrNull()
                ?: return QueueOutcome.ATTACHMENT_FAILED
            if (!AttachmentLimits.withinCap(bytes.size.toLong())) {
                return QueueOutcome.ATTACHMENT_FAILED
            }
        }
        val entry = OutboxEntry(
            id = requestId,
            conversationId = conversationId,
            text = userText.trim(),
            language = language,
            attachment = attachment?.let {
                OutboxAttachment(
                    name = it.name,
                    mime = it.mime,
                    size = it.size,
                    // Replaced with the real path once the write succeeds.
                    path = "",
                )
            },
            createdAt = System.currentTimeMillis(),
            // The live send already counted as the first attempt.
            attempts = 1,
            nextAttemptAt = System.currentTimeMillis() + OutboxBackoff.delayFor(1),
        )
        return when (OutboxStore.enqueue(context, entry, bytes)) {
            is OutboxQueueResult.Queued -> QueueOutcome.QUEUED
            OutboxQueueResult.Full -> QueueOutcome.FULL
            OutboxQueueResult.AttachmentFailed -> QueueOutcome.ATTACHMENT_FAILED
        }
    }

    private fun onQueued(outcome: QueueOutcome, requestId: String, conversationId: String) {
        if (cleared) return
        when (outcome) {
            QueueOutcome.QUEUED -> {
                EventLog.add("Turn queued in the outbox")
                push(
                    ConversationStore.setMessageDelivery(
                        context,
                        conversationId,
                        requestId,
                        MessageDelivery.WAITING,
                    ),
                )
                state.emit(ConversationUiEvent.PendingChanged(requestId, MessageDelivery.WAITING, null))
                if (isConfigured) OutboxScheduler(context).armNext()
            }
            QueueOutcome.FULL -> showError(text(R.string.outbox_full), offline = true)
            QueueOutcome.ATTACHMENT_FAILED -> showError(text(R.string.outbox_attachment_failed))
        }
    }

    /** The transcript's Cancel action on a waiting or failed turn. */
    fun cancelQueued(requestId: String) {
        val entry = OutboxStore.get(context, requestId) ?: return
        OutboxStore.remove(context, requestId)
        push(
            ConversationStore.setMessageDelivery(
                context,
                entry.conversationId,
                requestId,
                MessageDelivery.NOT_SENT,
            ),
        )
        state.emit(ConversationUiEvent.PendingChanged(requestId, MessageDelivery.NOT_SENT, null))
        OutboxScheduler(context).armNext()
        EventLog.add("Outbox entry cancelled")
    }

    /** The transcript's Retry action on a definitively failed turn. */
    fun retryQueued(requestId: String) {
        val entry = OutboxStore.markForRetry(context, requestId) ?: return
        push(
            ConversationStore.setMessageDelivery(
                context,
                entry.conversationId,
                requestId,
                MessageDelivery.WAITING,
            ),
        )
        state.emit(ConversationUiEvent.PendingChanged(requestId, MessageDelivery.WAITING, null))
        OutboxWorker.attemptNow(context, "manual retry")
    }

    /** Interrupt: drop capture, speech, and the turn, keeping whatever text was streamed. */
    fun stopEverything(setIdle: Boolean = true) {
        voiceCtl.stopCaptureForInterrupt()
        speech.cancel()
        speech.resetBuffer()
        reply.stop()
        // Only a capture already given to a turn ends here; a fresh capture still waits for its turn.
        if (screenInTurn) clearScreen()
        state.setPartial("")
        state.settleReply(reply.textSnapshot)
        if (setIdle) applyState(AssistantState.IDLE)
    }

    private fun finishReply(text: String) {
        speech.finishReply()
        val usage = reply.reportedUsage
        val card = replyCard
        state.finishReply(text, usage)
        // One write per turn: streaming deltas only touch the UI. Regenerate rewrites the turn
        // that was long-pressed instead of appending a second assistant reply.
        val ordinal = reply.replaceOrdinal
        if (ordinal != null) {
            ConversationStore.replaceAssistant(
                context,
                reply.conversationId,
                ordinal,
                text,
                usage,
                card,
            )
            push(ConversationStore.snapshot(context, reply.conversationId))
        } else {
            push(ConversationStore.upsertAssistant(context, reply.conversationId, text, usage, card))
        }
        replyCard = null
        reply.clearReplacement()
        if (screenInTurn) clearScreen()
        if (!speech.active && !speech.hasPending && state.assistantState != AssistantState.LISTENING) {
            applyState(AssistantState.IDLE)
        }
    }

    /**
     * A running tool replaces "Thinking" with a friendly label; finishing returns to "Thinking"
     * only while the turn is still reasoning, never over a terminal or speaking state.
     */
    private fun onToolStatus(name: String, running: Boolean) {
        if (state.assistantState != AssistantState.THINKING) return
        val thinking = text(R.string.conversation_status_thinking)
        state.setBusy(if (running) ToolStatus.label(name) ?: thinking else thinking)
    }

    /** Keeps the busy label durable across a rotation without drawing it a second time. */
    private fun applyState(newState: AssistantState) {
        when (newState) {
            AssistantState.SENDING ->
                state.adoptBusy(text(R.string.conversation_status_sending))
            AssistantState.THINKING ->
                state.adoptBusy(text(R.string.conversation_status_thinking))
            else -> Unit
        }
        state.setState(newState)
    }

    private fun push(conversation: Conversation?) {
        conversation?.let { ConversationSync.push(context, it) }
    }

    private fun text(id: Int): String = context.getString(id)
}
