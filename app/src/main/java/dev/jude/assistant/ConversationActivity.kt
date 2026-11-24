package dev.jude.assistant

import android.Manifest
import android.app.KeyguardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import dev.jude.assistant.databinding.ActivityConversationBinding
import java.util.Locale

/**
 * The assistant surface: transcript, animated orb, push-to-talk, streaming replies.
 *
 * Push-to-talk by default: the turn ends when the user taps the orb again. The opt-in
 * "Send after a pause" setting lets Soniox endpoint detection end the turn instead.
 * Swipe up from the bottom bar to swap the orb for the composer; swipe sideways to start a new
 * conversation or open the list. Diagnostics live in Settings; this screen is the product.
 */
class ConversationActivity : JudeActivity(), ConfirmationGate.Host {

    private lateinit var binding: ActivityConversationBinding

    /** Owns the Allow/Cancel bottom sheet. */
    private lateinit var confirmation: ConfirmationPresenter

    /** Owns the transcript list and its streaming bubble. */
    private lateinit var transcript: TranscriptView

    /** Owns the status chrome: mode, greeting, orb, hint, pill, busy dots, and error copy. */
    private lateinit var status: TurnStatusPresenter

    /** Owns the developer voice-test dialog and its one-shot intent flag. */
    private lateinit var devTests: DevTestPanel

    private lateinit var tokens: TokenProvider
    private lateinit var backend: JudeBackend

    /** Owns capture, the STT socket, the no-speech timeout, key retry, and dictation. */
    private lateinit var voiceCtl: VoiceTurnController

    /** Owns sentence flushing, the speech queue, key prefetching, and playback. */
    private lateinit var speech: SpeechQueue

    /** Owns the picker, the pending attachment bytes, and the cached-copy viewer. */
    private lateinit var attachments: AttachmentFlow

    /** Owns the streaming reply, its attachment upload, and the turn generation. */
    private lateinit var reply: ReplyTurn

    /** Bottom-bar swipe handling; forwards decisions back to the activity. */
    private lateinit var gestures: SwipeGestures

    /** The endpoint the engines were built with, so a Settings change applies without a restart. */
    private var enginesConnection: BackendConnection? = null

    /** Local history id, sent to the backend as the conversation id. Initialized from the store. */
    private var activeConversationId: String = ConversationStore.INITIAL_ID

    /** Set when the assistant gesture arrives on the lock screen: talk only once the UI is shown. */
    private var voiceEntryPending = false

    /** Registered for exactly one resume/pause window, so a second collector is not overwritten. */
    private val actionListener: (ActionEvent) -> Unit = { event -> onActionEvent(event) }

    private val mainHandler = Handler(Looper.getMainLooper())

    private val state: AssistantState get() = status.state

    /** Periodic reachability probe: lets the orb warn about a stopped laptop before speech. */
    private val backendProbe = object : Runnable {
        override fun run() {
            probeBackend()
            mainHandler.postDelayed(this, PROBE_INTERVAL_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val voiceEntry = consumeVoiceEntry(intent)
        if (voiceEntry) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        window.setDecorFitsSystemWindows(false)
        binding = ActivityConversationBinding.inflate(layoutInflater)
        setContentView(binding.root)

        status = TurnStatusPresenter(
            this,
            binding,
            judeSkin,
            judePalette,
            judeType,
            object : TurnStatusPresenter.Callbacks {
                override fun isTurnBusy(): Boolean =
                    voiceCtl.active || reply.awaiting || speech.active || speech.hasPending

                override fun pendingAttachment(): ChatAttachment? = attachments.pending

                override fun autoSend(): Boolean = VoiceSettings.autoSend(this@ConversationActivity)
            },
        )
        status.styleScreen()
        status.applyWindowInsets()
        devTests = DevTestPanel(this, judeSkin, object : DevTestPanel.Callbacks {
            override fun ensureEngines() = this@ConversationActivity.ensureEngines()

            override fun speak(text: String, language: String) {
                speech.replyLanguage = language
                reply.settle()
                speech.enqueue(text, language, explicit = true)
            }

            override fun beginLoopback(language: String) {
                speech.replyLanguage = language
                startListening()
            }

            override fun stopListening() = voiceCtl.stopListening()

            override fun isListening(): Boolean = voiceCtl.listening

            override fun playPhrase(text: String, language: String) {
                speech.playPhrase(text, language) { e ->
                    showError(getString(R.string.conversation_error_voice_key, e.message))
                }
            }
        })

        transcript = TranscriptView(this, binding, judeSkin) { attachment ->
            attachments.open(attachment)
        }

        // Restore the last active transcript before anything can write to the store again.
        val conversation = ConversationStore.active(this)
        activeConversationId = conversation.id
        transcript.load(conversation)

        status.applyGreeting()
        status.applyMode(text = false, animate = false)

        ensureEngines()

        binding.orb.setOnClickListener { onOrbTap() }
        binding.stopVoice.setOnClickListener { stopEverything() }
        binding.cancelTurn.setOnClickListener {
            binding.cancelTurn.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            voiceCtl.cancelTurn()
        }
        binding.pauseTurn.setOnClickListener {
            binding.pauseTurn.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            togglePause()
        }
        binding.useText.setOnClickListener { status.editTranscriptAsText { voiceCtl.cancelTurn() } }
        binding.attachOrb.setOnClickListener { chooseAttachment() }
        binding.attachComposer.setOnClickListener { chooseAttachment() }
        binding.removeAttachment.setOnClickListener { clearAttachment() }
        binding.burger.setOnClickListener {
            startActivity(Intent(this, ConversationListActivity::class.java))
        }
        binding.settings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        binding.send.setOnClickListener { sendTypedMessage() }
        binding.dictate.setOnClickListener { onDictateTap() }
        binding.input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = status.updateSendState()
        })
        status.updateSendState()

        binding.orb.contentDescription = getString(R.string.conversation_orb_talk)

        if (!backend.isConfigured) {
            showError(getString(R.string.conversation_error_backend_missing))
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    voiceCtl.listening -> voiceCtl.stopListening()
                    state == AssistantState.ARMED || state == AssistantState.CONNECTING -> voiceCtl.cancelTurn()
                    voiceCtl.dictating -> voiceCtl.stopDictation()
                    reply.awaiting || speech.active || speech.hasPending -> stopEverything()
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        })

        devTests.restore(savedInstanceState)
        if (devTests.consume(intent) && !devTests.shown) {
            binding.root.post {
                devTests.markShown()
                devTests.open()
            }
        }

        // The local transcript is already on screen; pull remote changes without blocking startup.
        pullRemoteConversations()

        if (voiceEntry) beginVoiceEntry()
    }

    /**
     * Merges newer backend snapshots into the store, then reloads only when this screen is idle:
     * a streaming reply keeps ownership of its bubbles until it finishes.
     */
    private fun pullRemoteConversations() {
        ConversationSync.pullAll(this) { changed ->
            if (!changed || isFinishing || isDestroyed) return@pullAll
            if (reply.awaiting) return@pullAll
            val conversation = ConversationStore.snapshot(this, activeConversationId)
                ?: return@pullAll
            transcript.load(conversation)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (devTests.consume(intent)) binding.root.post { devTests.open() }
        if (consumeVoiceEntry(intent)) beginVoiceEntry()
    }

    /**
     * A voice entry comes from the system assistant gesture through [JudeSession]. It must open the
     * conversation in talk mode and start capture immediately, even if a turn was already active.
     */
    private fun beginVoiceEntry() {
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        status.applyMode(text = false, animate = false)
        // HyperOS does not let a third-party window sit above its lock screen: the activity is
        // resumed behind the keyguard and only the system assistant surface is visible. Ask the
        // keyguard to step aside; on a secure lock this becomes the unlock prompt instead, so the
        // turn waits for window focus instead of capturing audio behind the lock screen.
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (keyguard?.isKeyguardLocked == true) {
            voiceEntryPending = true
            keyguard.requestDismissKeyguard(this, null)
        } else {
            binding.root.post { startListening() }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && voiceEntryPending) {
            voiceEntryPending = false
            binding.root.post { startListening() }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        devTests.save(outState)
    }

    /** One-shot extra from the assistant session: it must not survive a rotation. */
    private fun consumeVoiceEntry(source: Intent?): Boolean {
        if (source?.getBooleanExtra(EXTRA_VOICE_ENTRY, false) != true) return false
        source.removeExtra(EXTRA_VOICE_ENTRY)
        return true
    }

    // -------------------------------------------------------------- gestures

    /**
     * Swipes are observed here instead of in a child so the transcript keeps its normal scrolling
     * and taps: dispatch always passes the event through to the view hierarchy.
     */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        gestures.track(ev)
        return super.dispatchTouchEvent(ev)
    }

    // -------------------------------------------------------------- engines

    private fun ensureEngines() {
        val connection = BackendConfig(this).connection
        if (!::tokens.isInitialized || !::backend.isInitialized) {
            tokens = TokenProvider(
                backendUrl = connection.url,
                backendToken = connection.token,
            )
            backend = JudeBackend(connection.url, connection.token)
            enginesConnection = connection
        }
        if (!::gestures.isInitialized) {
            gestures = SwipeGestures(this, binding, object : SwipeGestures.Callbacks {
                override fun toggleMode(): Boolean = status.toggleMode()

                override fun newConversation() = this@ConversationActivity.newConversation()

                override fun openConversationList() = this@ConversationActivity.startActivity(
                    Intent(this@ConversationActivity, ConversationListActivity::class.java),
                )
            })
        }
        if (!::voiceCtl.isInitialized) {
            voiceCtl = VoiceTurnController(this, tokens = { tokens }, callbacks = voiceCallbacks())
        }
        if (!::speech.isInitialized) {
            speech = SpeechQueue(
                this,
                tokens = { tokens },
                tts = SonioxTtsEngine(),
                callbacks = speechCallbacks(),
            )
        }
        if (!::attachments.isInitialized) {
            attachments = AttachmentFlow(
                this,
                backend = {
                    ensureEngines()
                    backend
                },
                callbacks = attachmentCallbacks(),
            )
        }
        if (!::reply.isInitialized) {
            reply = ReplyTurn(
                backend = {
                    ensureEngines()
                    backend
                },
                callbacks = replyCallbacks(),
            )
        }
        if (!::confirmation.isInitialized) {
            confirmation = ConfirmationPresenter(this, judeSkin)
        }
    }

    private fun replyCallbacks(): ReplyTurn.Callbacks = object : ReplyTurn.Callbacks {
        override fun conversationId(): String = activeConversationId

        override fun isActive(): Boolean = !isFinishing && !isDestroyed

        override fun onTurnStarted(language: String) {
            speech.replyLanguage = language
            speech.resetBuffer()
            transcript.resetStream()
        }

        override fun onState(state: AssistantState) = status.setState(state)

        override fun onDelta(delta: String, text: String) {
            speech.appendReply(delta)
            transcript.stream(text)
        }

        override fun onFinished(text: String) = finishReply(text)

        override fun onCancelled(text: String) {
            speech.cancel()
            finishReply(text)
            if (state != AssistantState.LISTENING) status.setState(AssistantState.IDLE)
        }

        override fun onTool(name: String, running: Boolean) = status.showToolStatus(name, running)

        override fun onError(message: String) = showError(message)

        override fun storeAttachmentId(conversationId: String, id: String): Conversation? =
            ConversationStore.setAttachmentId(this@ConversationActivity, conversationId, id)

        override fun onAttachmentUploaded(attachment: ChatAttachment, conversationId: String) {
            if (conversationId == activeConversationId) {
                transcript.replaceLastUserAttachment(attachment.toMeta())
            }
        }

        override fun storeAssistant(conversationId: String, text: String): Conversation? =
            ConversationStore.upsertAssistant(this@ConversationActivity, conversationId, text)

        override fun push(conversation: Conversation?) = pushConversation(conversation)
    }

    private fun attachmentCallbacks(): AttachmentFlow.Callbacks = object : AttachmentFlow.Callbacks {
        override fun onPendingChanged() {
            status.updateAttachmentUi()
            status.updateSendState()
        }

        override fun onError(message: String) = showError(message)
    }

    private fun speechCallbacks(): SpeechQueue.Callbacks = object : SpeechQueue.Callbacks {
        override fun isListening(): Boolean = voiceCtl.listening

        override fun isReplyComplete(): Boolean = reply.complete

        override fun currentState(): AssistantState = state

        override fun onState(state: AssistantState) = status.setState(state)

        override fun onError(message: String) = showError(message)
    }

    private fun voiceCallbacks(): VoiceTurnController.Callbacks = object : VoiceTurnController.Callbacks {
        override fun onState(state: AssistantState) = status.setState(state)

        override fun onLevel(level: Float) {
            if (state == AssistantState.ARMED ||
                state == AssistantState.CONNECTING ||
                state == AssistantState.LISTENING
            ) {
                binding.orb.setLevel(level)
            }
        }

        override fun onPartial(text: String) = status.updatePartial(text)

        override fun onDictationPartial(text: String) = status.applyDictationPartial(voiceCtl.mergeDictation(text.trim()))

        override fun onSegment(text: String, language: String) = onVoiceSegment(text, language)

        override fun onDictationFinished(merged: String?) = status.applyDictationResult(merged)

        override fun onDictationUi(active: Boolean) = status.setDictationUi(active)

        override fun onDictationFinishingUi() {
            binding.input.contentDescription = getString(R.string.conversation_dictation_finishing)
        }

        override fun onTranscribing() =
            status.setBusyStatus(getString(R.string.conversation_status_transcribing))

        override fun onNoSpeech() {
            binding.hint.text = getString(R.string.conversation_hint_nothing_heard)
        }

        override fun onError(message: String) = showError(message)

        override fun isReplyBusy(): Boolean = reply.awaiting || speech.active
    }

    /** A final STT segment becomes a user turn with whatever attachment was pending. */
    private fun onVoiceSegment(text: String, language: String) {
        val attachment = attachments.pending
        transcript.add(fromUser = true, text = text, attachment = attachment?.toMeta())
        pushConversation(
            ConversationStore.appendUser(
                this,
                activeConversationId,
                text,
                attachment?.toMeta(),
            ),
        )
        clearAttachment()
        reply.start(text, language, attachment)
    }

    /**
     * Settings is the only place the endpoint changes. Rebuild the engines on return instead of
     * waiting for a process restart, but never while a turn or reply is in flight.
     */
    private fun refreshEnginesIfEndpointChanged() {
        if (!::backend.isInitialized) return
        val connection = BackendConfig(this).connection
        if (connection == enginesConnection) return
        if (voiceCtl.active || reply.awaiting || speech.active || speech.hasPending) return
        tokens = TokenProvider(connection.url, connection.token)
        backend = JudeBackend(connection.url, connection.token)
        enginesConnection = connection
        status.backendReachable = null
        if (connection.isConfigured && ActionSettings.actionsEnabled(this)) {
            DeviceBridgeService.start(this)
        }
    }

    // ------------------------------------------------------------- listening

    private fun onOrbTap() {
        binding.orb.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
        status.hideKeyboard()
        when (state) {
            AssistantState.PAUSED -> voiceCtl.resumeListening()
            AssistantState.LISTENING -> voiceCtl.stopListening()
            AssistantState.ARMED, AssistantState.CONNECTING -> voiceCtl.cancelTurn()
            AssistantState.SENDING, AssistantState.THINKING, AssistantState.SPEAKING -> {
                stopEverything()
                startListening()
            }
            else -> startListening()
        }
    }

    private fun togglePause() {
        when (state) {
            AssistantState.PAUSED -> voiceCtl.resumeListening()
            AssistantState.LISTENING, AssistantState.ARMED, AssistantState.CONNECTING -> voiceCtl.pauseListening()
            else -> Unit
        }
    }

    // ---------------------------------------------------------- attachments

    private fun chooseAttachment() = attachments.choose()

    private fun clearAttachment() = attachments.clear()

    /** Only the display metadata is stored with the transcript, never the file bytes. */
    private fun ChatAttachment.toMeta(): AttachmentMeta = AttachmentMeta(name, mime, size, id)

    private fun startListening() {
        voiceCtl.wantsDictation = false
        status.hideKeyboard()
        // A voice turn always wins: drop dictation and keep whatever the composer already holds.
        voiceCtl.cancelDictation()
        // A known-offline laptop cannot mint a speech key: say so before the user starts talking.
        if (status.backendReachable == false) {
            EventLog.add("Voice turn blocked: backend unreachable")
            showError(getString(R.string.conversation_error_laptop_offline_type))
            status.markOfflineBlocked()
            // The cached result may be up to 15 s old; check again so a recovered laptop is usable.
            mainHandler.removeCallbacks(backendProbe)
            mainHandler.post(backendProbe)
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_MIC)
            return
        }
        ensureEngines()
        stopEverything(setIdle = false)
        // Capture starts now, before any key fetch or socket: the pre-roll covers both.
        voiceCtl.startTurn()
    }

    // -------------------------------------------------------------- composer
    /**
     * Typed messages have no STT language identification. The same hint pins the reply language
     * and picks the TTS voice: only English and Hungarian are supported, so any other system
     * locale falls back to English. Hungarian typing on an English phone reads back in English.
     */
    private fun typedLanguage(): String {
        val language = Locale.getDefault().language
        return if (language == "en" || language == "hu") language else "en"
    }

    private fun sendTypedMessage() {
        val text = binding.input.text.toString().trim()
        val attachment = attachments.pending
        if (text.isEmpty() && attachment == null) return
        status.hideKeyboard()
        voiceCtl.cancelDictation()
        // A typed turn interrupts an in-flight voice turn or spoken reply, like tapping the orb.
        if (voiceCtl.listening || reply.awaiting || speech.active || speech.hasPending) {
            stopEverything(setIdle = false)
        }
        binding.input.text?.clear()
        transcript.add(fromUser = true, text = text, attachment = attachment?.toMeta())
        pushConversation(
            ConversationStore.appendUser(this, activeConversationId, text, attachment?.toMeta()),
        )
        clearAttachment()
        reply.start(text, typedLanguage(), attachment)
    }

    private fun onDictateTap() {
        binding.dictate.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
        if (voiceCtl.dictating) {
            voiceCtl.stopDictation()
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            voiceCtl.wantsDictation = true
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_MIC)
            return
        }
        startDictation()
    }

    private fun startDictation() {
        if (status.backendReachable == false) {
            EventLog.add("Dictation blocked: backend unreachable")
            Toast.makeText(
                this,
                getString(R.string.conversation_error_dictation_offline),
                Toast.LENGTH_SHORT,
            ).show()
            return
        }
        ensureEngines()
        status.hideKeyboard()
        // One audio session at a time: dictation replaces any voice turn or spoken reply.
        stopEverything()
        voiceCtl.startDictation(binding.input.text.toString())
    }

    // --------------------------------------------------------------- backend

    private fun finishReply(text: String) {
        speech.finishReply()
        transcript.complete(text)
        // One write per turn: streaming deltas only touch the UI.
        pushConversation(
            ConversationStore.upsertAssistant(this, reply.conversationId, text),
        )
        if (!speech.active && !speech.hasPending && state != AssistantState.LISTENING) {
            status.setState(AssistantState.IDLE)
        }
    }

    private fun newConversation() {
        reply.invalidate()
        voiceCtl.cancelDictation()
        stopEverything()
        clearAttachment()
        val current = ConversationStore.active(this)
        // Swiping left on an untouched thread keeps it: no stack of empty conversations and no
        // wasted backend session. The transcript is still reset so any stale bubble disappears.
        if (current.messages.isEmpty()) {
            activeConversationId = current.id
            reply.clearText()
            transcript.load(current)
            status.applyGreeting()
            binding.emptyState.animate().alpha(1f).setDuration(180).start()
            status.setState(AssistantState.IDLE)
            return
        }
        // A fresh id gets its own backend session on its first prompt; the old one is kept intact.
        val conversation = ConversationStore.create(this)
        pushConversation(conversation)
        activeConversationId = conversation.id
        reply.clearText()
        transcript.load(conversation)
        status.applyGreeting()
        binding.emptyState.animate().alpha(1f).setDuration(180).start()
        status.setState(AssistantState.IDLE)
    }

    /** Switches to a stored conversation chosen on the list screen. */
    private fun selectConversation(id: String) {
        if (id == activeConversationId) return
        val conversation = ConversationStore.list(this).firstOrNull { it.id == id } ?: return
        reply.invalidate()
        voiceCtl.cancelDictation()
        stopEverything()
        clearAttachment()
        ConversationStore.select(this, id)
        activeConversationId = id
        reply.clearText()
        transcript.load(conversation)
        status.setState(AssistantState.IDLE)
    }

    // --------------------------------------------------------------- speaking

    private fun spokenRepliesEnabled(): Boolean = VoiceSettings.spokenReplies(this)

    private fun stopEverything(setIdle: Boolean = true) {
        voiceCtl.stopCaptureForInterrupt()
        speech.cancel()
        speech.resetBuffer()
        reply.stop()
        status.updatePartial("")
        transcript.settleStream(reply.textSnapshot)
        if (setIdle) status.setState(AssistantState.IDLE)
    }

    // ------------------------------------------------------------- transcript

    /**
     * Storage and sync are separate phases: the store returns the changed transcript and this
     * screen decides to push it. Null means the mutation was a no-op.
     */
    private fun pushConversation(conversation: Conversation?) {
        conversation?.let { ConversationSync.push(this, it) }
    }

    /** Shown inline as soon as the phone executes an action, before the reply is spoken. */
    private fun onActionEvent(event: ActionEvent) {
        val chip = ActionCopy.chip(event) ?: return
        transcript.add(fromUser = false, text = "", chip = chip)
        // Persist the badge with the transcript so it survives a restart, like text turns do.
        val target = if (reply.awaiting) reply.conversationId else activeConversationId
        pushConversation(
            ConversationStore.appendChip(this, target, chip.text, chip.ok, chip.detail),
        )
    }

    // ---------------------------------------------------------------- states

    /** Probes `/health` so the idle hint and the orb reflect a stopped backend before speech. */
    private fun probeBackend() {
        if (!::backend.isInitialized) return
        backend.probe { reachable ->
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                val changed = status.backendReachable != reachable
                status.backendReachable = reachable
                if (changed) {
                    EventLog.add(if (reachable) "Backend reachable" else "Backend unreachable")
                }
                when {
                    state == AssistantState.IDLE && changed -> status.setState(AssistantState.IDLE)
                    reachable && status.offlineBlocked && state == AssistantState.ERROR ->
                        status.setState(AssistantState.IDLE)
                }
            }
        }
    }

    private fun showError(message: String) {
        voiceCtl.abort()
        reply.settle()
        speech.cancel()
        status.showError(message)
    }

    // ------------------------------------------------------------- lifecycle

    override fun onStart() {
        super.onStart()
        if (backend.isConfigured && ActionSettings.actionsEnabled(this)) DeviceBridgeService.start(this)
        if (SpotifyAuth.configured()) SpotifyAuth.warmUp(this)
    }

    override fun onResume() {
        super.onResume()
        AppVisibility.visible = true
        refreshEnginesIfEndpointChanged()
        ConfirmationGate.attach(this)
        ActionEvents.addListener(actionListener)
        // Returning from settings with readback now off: stop the current sentence, settle.
        if (!spokenRepliesEnabled() && (speech.active || state == AssistantState.SPEAKING)) {
            speech.cancel()
            if (!voiceCtl.listening) status.setState(AssistantState.IDLE)
        }
        if (CapabilityState.notificationAccess(this) && !JudeNotificationListener.connected()) {
            JudeNotificationListener.rebind(this)
        }
        // A selection made on the conversation list applies as soon as we are back.
        val storeActive = ConversationStore.activeId(this)
        if (storeActive != activeConversationId) selectConversation(storeActive)
        // Reachability drives the idle hint: probe now and keep it fresh while visible.
        mainHandler.removeCallbacks(backendProbe)
        mainHandler.post(backendProbe)
    }

    override fun onPause() {
        AppVisibility.visible = false
        ConfirmationGate.detach(this)
        confirmation.dismiss()
        ActionEvents.removeListener(actionListener)
        mainHandler.removeCallbacks(backendProbe)
        voiceCtl.onPauseCapture()
        voiceCtl.cancelDictation()
        super.onPause()
    }

    // --------------------------------------------------------- confirmations

    override fun showConfirmation(request: ConfirmationRequest, onResult: (Boolean) -> Unit) {
        confirmation.show(request, onResult)
    }

    override fun dismissConfirmation() {
        confirmation.dismiss()
    }

    override fun onStop() {
        // A voice entry that never got past the lock screen must not open the mic later.
        voiceEntryPending = false
        if (!ActionSettings.backgroundEnabled(this)) DeviceBridgeService.stop(this)
        super.onStop()
    }

    override fun onDestroy() {
        voiceCtl.dispose()
        mainHandler.removeCallbacksAndMessages(null)
        status.dispose()
        devTests.dispose()
        speech.dispose()
        reply.dispose()
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_MIC) return
        val granted = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
        val forDictation = voiceCtl.wantsDictation
        voiceCtl.wantsDictation = false
        if (granted) {
            if (forDictation) startDictation() else startListening()
        } else {
            showError(getString(R.string.conversation_error_mic_required))
        }
    }

    companion object {
        const val EXTRA_DEV_TESTS = "dev_tests"
        const val EXTRA_VOICE_ENTRY = "voice_entry"
        private const val REQUEST_MIC = 11
        /** How often the visible screen re-probes `/health` for the offline hint. */
        private const val PROBE_INTERVAL_MS = 15_000L
        private const val MODE_FADE_MS = 160L
    }
}

