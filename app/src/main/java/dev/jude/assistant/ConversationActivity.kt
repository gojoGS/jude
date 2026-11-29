package dev.jude.assistant

import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.Manifest
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.ViewModelProvider
import dev.jude.assistant.databinding.ActivityConversationBinding
import dev.jude.contracts.CancelReminderArgs
import java.io.File


/**
 * The assistant surface: transcript, animated orb, push-to-talk, streaming replies.
 *
 * Push-to-talk by default: the turn ends when the user taps the orb again. The opt-in
 * "Send after a pause" setting lets Soniox endpoint detection end the turn instead.
 * Swipe up from the bottom bar to swap the orb for the composer; swipe sideways to start a new
 * conversation or open the list. Diagnostics live in Settings; this screen is the product.
 *
 * The screen renders only. [ConversationHolder] owns the turn, speech, capture, attachment, and
 * conversation ids, so a rotation re-attaches to the same turn instead of cancelling it.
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

    /** Retained owner of the turn, speech, capture, attachment, and conversation ids. */
    private lateinit var holder: ConversationHolder

    /** Bottom-bar swipe handling; forwards decisions back to the activity. */
    private lateinit var gestures: SwipeGestures

    /** The system file picker, which only an activity can register. */
    private lateinit var attachmentPicker: ActivityResultLauncher<Array<String>>

    /** Set when the assistant gesture arrives on the lock screen: talk only once the UI is shown. */
    private var voiceEntryPending = false

    /** Registered for exactly one resume/pause window, so a second collector is not overwritten. */
    private val actionListener: (ActionEvent) -> Unit = { event -> onActionEvent(event) }

    /** The outbox finished a turn for some conversation; reload it when it is the one on screen. */
    private val outboxListener: (String) -> Unit = { conversationId ->
        if (conversationId == holder.state.activeConversationId && !holder.replyAwaiting) {
            transcript.load(holder.conversation())
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    private val state: AssistantState get() = holder.state.assistantState

    private val conversationUi = ConversationUi { event -> onConversationEvent(event) }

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

        holder = ViewModelProvider(this)[ConversationHolder::class.java]
        // A rotation keeps this holder; only process death has a bundle worth applying.
        holder.restoreIfFresh(savedInstanceState?.savedValues()?.let(ConversationSaved::fromMap))

        status = TurnStatusPresenter(
            this,
            binding,
            judeSkin,
            judePalette,
            judeType,
            object : TurnStatusPresenter.Callbacks {
                override fun pendingAttachment(): ChatAttachment? = holder.pendingAttachment

                override fun autoSend(): Boolean = VoiceSettings.autoSend(this@ConversationActivity)
            },
        )
        status.styleScreen()
        status.applyWindowInsets()
        devTests = DevTestPanel(this, judeSkin, object : DevTestPanel.Callbacks {
            override fun speak(text: String, language: String) {
                holder.setSpeechLanguage(language)
                holder.settleReply()
                holder.speak(text, language, explicit = true)
            }

            override fun beginLoopback(language: String) {
                holder.setSpeechLanguage(language)
                startListening()
            }

            override fun stopListening() = holder.stopListening()

            override fun isListening(): Boolean = holder.listening

            override fun playPhrase(text: String, language: String) {
                holder.playPhrase(text, language) { e ->
                    holder.showError(getString(R.string.conversation_error_voice_key, e.message))
                }
            }
        })
        devTests.restore(holder.devTestsShown)

        attachmentPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) holder.loadAttachment(uri)
        }

        confirmation = ConfirmationPresenter(this, judeSkin)
        transcript = TranscriptView(
            this,
            binding,
            judeSkin,
            onOpenAttachment = { attachment -> holder.openAttachment(this, attachment) },
            onRegenerate = { id -> regenerateReply(id) },
            onOpenConversation = { id -> openConversation(id) },
            onOutboxRetry = { id -> holder.retryQueued(id) },
            onOutboxCancel = { id -> holder.cancelQueued(id) },
            onCancelTimer = { id -> cancelTimer(id) },
        )
        createGestures()

        // A briefing notification names its own conversation; select it before the transcript load.
        consumeConversationTarget(intent)?.let { ConversationStore.select(this, it) }

        // Restore the last active transcript before anything can write to the store again.
        transcript.load(holder.conversation())

        status.applyGreeting()
        status.applyMode(text = holder.state.textMode, animate = false)

        binding.orb.setOnClickListener { onOrbTap() }
        binding.stopVoice.setOnClickListener { holder.stopEverything() }
        binding.cancelTurn.setOnClickListener {
            binding.cancelTurn.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            holder.cancelVoiceTurn()
        }
        binding.pauseTurn.setOnClickListener {
            binding.pauseTurn.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            togglePause()
        }
        binding.useText.setOnClickListener {
            holder.setTextMode(true)
            status.editTranscriptAsText { holder.cancelVoiceTurn() }
        }
        binding.attachOrb.setOnClickListener { chooseAttachment() }
        binding.attachComposer.setOnClickListener { chooseAttachment() }
        binding.removeAttachment.setOnClickListener { holder.clearAttachment() }
        binding.readScreen.setOnClickListener { onReadScreenTap() }
        binding.screenAttachmentStop.setOnClickListener { holder.clearScreen() }
        refreshReadScreenAction()
        binding.burger.setOnClickListener {
            startActivity(Intent(this, ConversationListActivity::class.java))
        }
        binding.share.setOnClickListener { shareTranscript() }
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

        // The composer shows what this conversation had saved; a capture or a share that launched
        // this screen then merges its text into that draft and is never sent on its own.
        showDraft(holder.state.activeConversationId)
        consumeStagedContent(intent)

        if (!holder.isConfigured) {
            holder.showError(getString(R.string.conversation_error_backend_missing))
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    holder.listening -> holder.stopListening()
                    state == AssistantState.ARMED || state == AssistantState.CONNECTING ->
                        holder.cancelVoiceTurn()
                    holder.dictating -> holder.stopDictation()
                    holder.busy -> holder.stopEverything()
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        })

        if (devTests.consume(intent) && !devTests.shown) {
            binding.root.post {
                devTests.markShown()
                holder.markDevTestsShown()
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
            if (holder.replyAwaiting) return@pullAll
            val conversation = ConversationStore.snapshot(this, holder.state.activeConversationId)
                ?: return@pullAll
            transcript.load(conversation)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (devTests.consume(intent)) binding.root.post { devTests.open() }
        consumeConversationTarget(intent)?.let { id ->
            // A briefing conversation arrives while this screen is live: the composer text still
            // belongs to the old id, so it is saved before the switch.
            val previous = holder.state.activeConversationId
            saveDraft(previous)
            ConversationStore.select(this, id)
            holder.setActiveConversationId(id)
            AppVisibility.conversationId = id
            transcript.load(holder.conversation())
            showDraft(id)
            holder.setIdle()
        }
        if (consumeVoiceEntry(intent)) beginVoiceEntry()
        consumeStagedContent(intent)
    }

    /**
     * A voice entry comes from the system assistant gesture through [JudeSession]. It must open the
     * conversation in talk mode and start capture immediately, even if a turn was already active.
     */
    private fun beginVoiceEntry() {
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        holder.setTextMode(false, animate = false)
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
        outState.putSaved(holder.save().toMap())
    }

    /** One-shot extra from the assistant session: it must not survive a rotation. */
    private fun consumeVoiceEntry(source: Intent?): Boolean {
        if (source?.getBooleanExtra(EXTRA_VOICE_ENTRY, false) != true) return false
        source.removeExtra(EXTRA_VOICE_ENTRY)
        return true
    }

    /** One-shot conversation target from a briefing notification; consumed so rotation is plain. */
    private fun consumeConversationTarget(source: Intent?): String? {
        val id = source?.getStringExtra(EXTRA_CONVERSATION_ID)?.takeIf { it.isNotBlank() }
            ?: return null
        source.removeExtra(EXTRA_CONVERSATION_ID)
        return id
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

    private fun createGestures() {
        gestures = SwipeGestures(this, binding, object : SwipeGestures.Callbacks {
            override fun toggleMode(): Boolean = holder.toggleTextMode()

            override fun newConversation() = this@ConversationActivity.newConversation()

            override fun openConversationList() = this@ConversationActivity.startActivity(
                Intent(this@ConversationActivity, ConversationListActivity::class.java),
            )
        })
    }

    // ------------------------------------------------------------- listening

    private fun onOrbTap() {
        binding.orb.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        status.hideKeyboard()
        when (state) {
            AssistantState.PAUSED -> holder.resumeListening()
            AssistantState.LISTENING -> holder.stopListening()
            AssistantState.ARMED, AssistantState.CONNECTING -> holder.cancelVoiceTurn()
            AssistantState.SENDING, AssistantState.THINKING, AssistantState.SPEAKING -> {
                holder.stopEverything()
                startListening()
            }
            else -> startListening()
        }
    }

    private fun togglePause() {
        when (state) {
            AssistantState.PAUSED -> holder.resumeListening()
            AssistantState.LISTENING, AssistantState.ARMED, AssistantState.CONNECTING ->
                holder.pauseListening()
            else -> Unit
        }
    }

    // ------------------------------------------------------------ screen text

    /** The action exists only while the feature is opted in and the accessibility service is live. */
    private fun refreshReadScreenAction() {
        val available = ScreenSettings.enabled(this) && ScreenReaderService.connected()
        binding.readScreen.visibility = if (available) View.VISIBLE else View.GONE
        if (!ScreenSettings.enabled(this) && holder.state.screenLabel != null) holder.clearScreen()
    }

    /**
     * Reads the app behind Jude on the user's tap. With "ask every time" on (the default), a short
     * confirmation names the scope before anything is read; the capture itself never runs on its
     * own and its text is held by the holder for one turn only.
     */
    private fun onReadScreenTap() {
        if (!ScreenSettings.enabled(this) || !ScreenReaderService.connected()) {
            binding.hint.text = getString(R.string.screen_awareness_settings_summary_off)
            refreshReadScreenAction()
            return
        }
        if (holder.busy) {
            Toast.makeText(
                this,
                getString(R.string.conversation_screen_busy),
                Toast.LENGTH_SHORT,
            ).show()
            return
        }
        if (!ScreenSettings.askEveryTime(this)) {
            captureScreen()
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.conversation_screen_confirm_title)
            .setMessage(R.string.conversation_screen_confirm_message)
            .setPositiveButton(R.string.conversation_screen_confirm_read) { _, _ ->
                captureScreen()
            }
            .setNegativeButton(R.string.confirmation_cancel, null)
            .show()
            .also { judeSkin.applyDialog(it) }
    }

    /** Accessibility traversal can block briefly; keep it off the main thread and post one result. */
    private fun captureScreen() {
        binding.hint.text = getString(R.string.conversation_screen_reading)
        Thread {
            val result = ScreenReaderService.captureCurrent()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                when (result.status) {
                    ScreenCaptureStatus.CAPTURED ->
                        if (holder.attachScreen(result)) {
                            binding.hint.text = getString(
                                R.string.conversation_screen_attached,
                                result.appLabel,
                            )
                        } else {
                            binding.hint.text = getString(R.string.conversation_screen_busy)
                        }
                    ScreenCaptureStatus.BLOCKED -> binding.hint.text = getString(
                        R.string.conversation_screen_blocked,
                        result.appLabel.ifBlank { result.packageName },
                    )
                    ScreenCaptureStatus.OWN_APP ->
                        binding.hint.text = getString(R.string.conversation_screen_own_app)
                    ScreenCaptureStatus.EMPTY ->
                        binding.hint.text = getString(R.string.conversation_screen_empty)
                }
            }
        }.start()
    }

    private fun showScreenBanner(appLabel: String) {
        binding.screenAttachmentText.text =
            getString(R.string.conversation_screen_attached, appLabel)
        binding.screenAttachmentBar.visibility = View.VISIBLE
    }

    // ---------------------------------------------------------- attachments

    private fun chooseAttachment() = holder.chooseAttachment { types ->
        attachmentPicker.launch(types)
    }

    /**
     * Consumes a one-shot staged draft from the camera, a screenshot, or a share. The text joins
     * the composer; only the first image becomes the pending attachment because one chat turn
     * carries one attachment. The user still has to tap Send.
     */
    private fun consumeStagedContent(source: Intent?) {
        if (source == null) return
        val staged = CaptureStaging.consume(source)
        if (staged.isEmpty) return

        holder.cancelDictation()
        holder.setTextMode(true, animate = false)
        if (staged.text.isNotEmpty()) {
            val merged = CaptureStaging.combineText(binding.input.text.toString(), staged.text)
            binding.input.setText(merged)
            binding.input.setSelection(merged.length)
        }
        status.updateSendState()
        status.hideKeyboard()

        val first = staged.imagePaths.firstOrNull()
        if (first != null) {
            holder.loadAttachment(android.net.Uri.fromFile(File(first)))
            if (staged.imagePaths.size > 1) {
                Toast.makeText(
                    this,
                    "Jude sends one attachment per message; the first image is attached.",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
        EventLog.add("Staged ${if (first == null) "text" else "image"} in the composer")
    }

    /**
     * Long-press on an assistant bubble: resend the user turn that produced it and stream the
     * replacement into the same bubble.
     */
    /** The card's Cancel target: stop the phone-owned timer the reply started. */
    private fun cancelTimer(id: Long) {
        val result = ReminderTools(this).cancelReminder(CancelReminderArgs(id))
        binding.hint.text = if (result.ok) {
            getString(R.string.card_timer_cancelled)
        } else {
            result.message
        }
    }

    private fun regenerateReply(assistantId: Long) {
        if (holder.busy) {
            Toast.makeText(this, "Wait for the current turn to finish", Toast.LENGTH_SHORT).show()
            return
        }
        if (transcript.snapshot().none { it.id == assistantId }) {
            Toast.makeText(this, "No earlier user message to resend", Toast.LENGTH_SHORT).show()
            return
        }
        if (!holder.regenerate(assistantId, transcript.snapshot())) {
            Toast.makeText(this, "No earlier user message to resend", Toast.LENGTH_SHORT).show()
        }
    }

    /** Shares the stored transcript as plain text through the system chooser. */
    private fun shareTranscript() {
        val conversation = ConversationStore.snapshot(this, holder.state.activeConversationId)
        if (conversation == null) {
            Toast.makeText(this, "This conversation is not available to share", Toast.LENGTH_SHORT)
                .show()
            return
        }
        val title = ConversationListModel.resolveTitle(
            conversation.title,
            ConversationMetaStore.titleOverride(this, conversation.id),
        )
        val text = ConversationExport.build(title, conversation.updatedAt, conversation.messages)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, title)
            putExtra(Intent.EXTRA_TEXT, text)
        }
        try {
            startActivity(Intent.createChooser(send, "Share conversation"))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "No app can share this conversation", Toast.LENGTH_SHORT).show()
        }
    }

    private fun startListening() {
        holder.wantsDictation = false
        status.hideKeyboard()
        // A voice turn always wins: drop dictation and keep whatever the composer already holds.
        holder.cancelDictation()
        // A known-offline laptop cannot mint a speech key: say so before the user starts talking.
        if (holder.state.backendReachable == false) {
            holder.blockForOffline()
            // The cached result may be up to 15 s old; check again so a recovered laptop is usable.
            mainHandler.removeCallbacks(backendProbe)
            mainHandler.post(backendProbe)
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_MIC)
            return
        }
        // Capture starts now, before any key fetch or socket: the pre-roll covers both.
        holder.startListening()
    }

    // -------------------------------------------------------------- composer

    private fun sendTypedMessage() {
        val text = binding.input.text.toString().trim()
        if (!holder.canSend(text)) return
        status.hideKeyboard()
        val conversationId = holder.state.activeConversationId
        binding.input.text?.clear()
        ConversationDrafts.clear(this, conversationId)
        holder.sendTypedMessage(text)
    }

    /** Puts this conversation's saved composer text on screen; a missing draft clears it. */
    private fun showDraft(conversationId: String) {
        val draft = ConversationDrafts.draft(this, conversationId).orEmpty()
        if (binding.input.text.toString() == draft) return
        binding.input.setText(draft)
        binding.input.setSelection(draft.length)
    }

    /** The composer text belongs to the conversation on screen, so it is saved under its id. */
    private fun saveDraft(conversationId: String) {
        ConversationDrafts.save(this, conversationId, binding.input.text.toString())
    }

    private fun onDictateTap() {
        binding.dictate.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        if (holder.dictating) {
            holder.stopDictation()
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            holder.wantsDictation = true
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_MIC)
            return
        }
        startDictation()
    }

    private fun startDictation() {
        if (holder.state.backendReachable == false) {
            EventLog.add("Dictation blocked: backend unreachable")
            Toast.makeText(
                this,
                getString(R.string.conversation_error_dictation_offline),
                Toast.LENGTH_SHORT,
            ).show()
            return
        }
        status.hideKeyboard()
        // One audio session at a time: dictation replaces any voice turn or spoken reply.
        holder.startDictation(binding.input.text.toString())
    }

    // --------------------------------------------------------------- backend

    /**
     * Opens an earlier conversation from a recall chip. The thread already on screen is a no-op,
     * so a chip tapped mid-reply cannot reload the transcript under the running turn.
     */
    private fun openConversation(id: String) {
        if (id == holder.state.activeConversationId) return
        if (ConversationStore.snapshot(this, id) == null) {
            Toast.makeText(this, R.string.conversation_missing, Toast.LENGTH_SHORT).show()
            return
        }
        startActivity(
            Intent(this, ConversationActivity::class.java)
                .putExtra(EXTRA_CONVERSATION_ID, id),
        )
    }

    private fun newConversation() {
        // The typed text belongs to the old id; save it before the holder can switch away.
        val previous = holder.state.activeConversationId
        saveDraft(previous)
        val conversation = holder.newConversation()
        AppVisibility.conversationId = conversation.id
        // A reused thread keeps its composer text; a genuinely new one starts blank.
        if (conversation.id != previous) showDraft(conversation.id)
        transcript.load(conversation)
        status.applyGreeting()
        binding.emptyState.animate().alpha(1f).setDuration(180).start()
        holder.setIdle()
    }

    // --------------------------------------------------------------- speaking

    private fun spokenRepliesEnabled(): Boolean = VoiceSettings.spokenReplies(this)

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
        val target = if (holder.replyAwaiting) {
            holder.replyConversationId
        } else {
            holder.state.activeConversationId
        }
        pushConversation(
            ConversationStore.appendChip(this, target, chip.text, chip.ok, chip.detail),
        )
    }

    // ---------------------------------------------------------------- states

    /** Probes `/health` so the idle hint and the orb reflect a stopped backend before speech. */
    private fun probeBackend() {
        holder.probe { reachable ->
            if (isFinishing || isDestroyed) return@probe
            holder.onProbeResult(reachable)
        }
    }

    // -------------------------------------------------------------- rendering

    /** The only path from retained state to views; every event is safe at any time. */
    private fun onConversationEvent(event: ConversationUiEvent) {
        when (event) {
            is ConversationUiEvent.Reachable -> status.backendReachable = event.reachable
            is ConversationUiEvent.StateChanged -> status.setState(event.state)
            is ConversationUiEvent.ModeChanged -> status.applyMode(event.text, event.animate)
            is ConversationUiEvent.Busy -> status.setBusyStatus(event.label)
            is ConversationUiEvent.Partial -> status.updatePartial(event.text)
            is ConversationUiEvent.Notice -> binding.hint.text = event.text
            is ConversationUiEvent.Failed -> {
                status.showError(event.message)
                if (event.offline) status.markOfflineBlocked()
            }
            ConversationUiEvent.ReplyStarted -> transcript.resetStream()
            is ConversationUiEvent.RegenerateStarted -> transcript.beginReplacement(event.messageId)
            is ConversationUiEvent.ReplyDelta -> transcript.stream(event.text)
            is ConversationUiEvent.ReplyFinished -> transcript.complete(event.text, event.usage)
            is ConversationUiEvent.ReplySettled ->
                transcript.settleStream(event.text, event.usage)
            is ConversationUiEvent.TranscriptNotice ->
                transcript.add(fromUser = false, text = "", chip = ActionChip(event.text, true))
            is ConversationUiEvent.TranscriptChip ->
                transcript.add(fromUser = false, text = "", chip = event.chip)
            is ConversationUiEvent.TranscriptCardEvent -> transcript.card(event.card)
            is ConversationUiEvent.UserTurn ->
                transcript.add(
                    fromUser = true,
                    text = event.text,
                    attachment = event.attachment,
                    requestId = event.requestId,
                )
            is ConversationUiEvent.PendingChanged ->
                transcript.setDelivery(event.requestId, event.delivery, event.error)
            is ConversationUiEvent.AttachmentUploaded ->
                transcript.replaceLastUserAttachment(event.attachment)
            ConversationUiEvent.PendingAttachmentChanged -> {
                status.updateAttachmentUi()
                status.updateSendState()
            }
            is ConversationUiEvent.ScreenAttached -> showScreenBanner(event.appLabel)
            ConversationUiEvent.ScreenCleared ->
                binding.screenAttachmentBar.visibility = View.GONE
            is ConversationUiEvent.Level -> {
                if (state == AssistantState.ARMED ||
                    state == AssistantState.CONNECTING ||
                    state == AssistantState.LISTENING
                ) {
                    binding.orb.setLevel(event.level)
                }
            }
            is ConversationUiEvent.DictationUi -> status.setDictationUi(event.active)
            is ConversationUiEvent.DictationPartial -> status.applyDictationPartial(event.merged)
            is ConversationUiEvent.DictationFinished -> status.applyDictationResult(event.merged)
            ConversationUiEvent.DictationFinishing ->
                binding.input.contentDescription = getString(R.string.conversation_dictation_finishing)
        }
    }

    // ------------------------------------------------------------- lifecycle

    override fun onStart() {
        super.onStart()
        // Draw the retained state before anything can arrive: a rotation picks up mid-stream.
        holder.attach(conversationUi)
        if (holder.isConfigured && ActionSettings.actionsEnabled(this)) DeviceBridgeService.start(this)
        if (SpotifyAuth.configured()) SpotifyAuth.warmUp(this)
    }

    override fun onResume() {
        super.onResume()
        AppVisibility.visible = true
        if (holder.refreshEnginesIfEndpointChanged()) {
            holder.clearReachability()
            if (holder.connection.isConfigured && ActionSettings.actionsEnabled(this)) {
                DeviceBridgeService.start(this)
            }
        }
        ConfirmationGate.attach(this)
        ActionEvents.addListener(actionListener)
        OutboxEvents.addListener(outboxListener)
        // Returning from settings with readback now off: stop the current sentence, settle.
        if (!spokenRepliesEnabled() && (holder.speaking || state == AssistantState.SPEAKING)) {
            holder.stopSpeech()
            if (!holder.listening) holder.setIdle()
        }
        if (CapabilityState.notificationAccess(this) && !JudeNotificationListener.connected()) {
            JudeNotificationListener.rebind(this)
        }
        // A selection made on the conversation list applies as soon as we are back. The composer
        // text was saved under the old id in onPause, so the new conversation's draft replaces it.
        holder.syncActiveFromStore()?.let { conversation ->
            transcript.load(conversation)
            showDraft(conversation.id)
            holder.setIdle()
        }
        // A queued answer can land while this screen is paused and its event is then missed, so
        // the stored transcript is authoritative on return.
        if (!holder.replyAwaiting && state == AssistantState.IDLE) {
            transcript.load(holder.conversation())
        }
        AppVisibility.conversationId = holder.state.activeConversationId
        // A grant or the opt-in changed in Settings while this screen was paused.
        refreshReadScreenAction()
        // Reachability drives the idle hint: probe now and keep it fresh while visible.
        mainHandler.removeCallbacks(backendProbe)
        mainHandler.post(backendProbe)
        // A resume is one of the outbox retry points; a due turn may already be waiting.
        OutboxWorker.attemptNow(this, "screen resume")
    }

    override fun onPause() {
        AppVisibility.visible = false
        AppVisibility.conversationId = null
        ConfirmationGate.detach(this)
        confirmation.dismiss()
        ActionEvents.removeListener(actionListener)
        OutboxEvents.removeListener(outboxListener)
        mainHandler.removeCallbacks(backendProbe)
        holder.onPauseCapture()
        holder.cancelDictation()
        // The composer is the conversation's draft; the holder still names the conversation the
        // text was typed in.
        saveDraft(holder.state.activeConversationId)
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
        // Detach first: a late speaker or socket callback must land in the holder, never a stopped view.
        holder.detach(conversationUi)
        // A voice entry that never got past the lock screen must not open the mic later.
        voiceEntryPending = false
        if (!ActionSettings.backgroundEnabled(this)) DeviceBridgeService.stop(this)
        super.onStop()
    }

    override fun onDestroy() {
        holder.detach(conversationUi)
        mainHandler.removeCallbacksAndMessages(null)
        status.dispose()
        devTests.dispose()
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
        val forDictation = holder.wantsDictation
        holder.wantsDictation = false
        if (granted) {
            if (forDictation) startDictation() else startListening()
        } else {
            holder.showError(getString(R.string.conversation_error_mic_required))
        }
    }

    // ----------------------------------------------------------- saved state

    private fun Bundle.putSaved(values: Map<String, Any>) {
        for ((key, value) in values) {
            when (value) {
                is String -> putString(key, value)
                is Boolean -> putBoolean(key, value)
                is Int -> putInt(key, value)
                is Long -> putLong(key, value)
            }
        }
    }

    private fun Bundle.savedValues(): Map<String, Any?> = keySet().associateWith { get(it) }

    companion object {
        const val EXTRA_DEV_TESTS = "dev_tests"
        const val EXTRA_VOICE_ENTRY = "voice_entry"
        const val EXTRA_CONVERSATION_ID = "conversation_id"
        private const val REQUEST_MIC = 11

        /**
         * Opens the assistant with a draft already staged: text in the composer and images as the
         * pending attachment. Nothing is sent; the user still taps Send.
         */
        fun stagedIntent(context: Context, text: String?, imagePaths: List<String>): Intent =
            Intent(context, ConversationActivity::class.java)
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP,
                )
                .also { CaptureStaging.applyTo(it, CaptureStaging.read(text, imagePaths)) }
        /** How often the visible screen re-probes `/health` for the offline hint. */
        private const val PROBE_INTERVAL_MS = 15_000L
        private const val MODE_FADE_MS = 160L
    }
}
