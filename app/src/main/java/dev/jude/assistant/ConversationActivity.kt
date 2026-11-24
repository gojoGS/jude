package dev.jude.assistant

import android.Manifest
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.text.Editable
import android.text.TextWatcher
import android.util.Base64
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.core.view.updatePadding
import androidx.recyclerview.widget.DefaultItemAnimator
import androidx.recyclerview.widget.LinearLayoutManager
import dev.jude.assistant.databinding.ActivityConversationBinding
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs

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
    private lateinit var adapter: ConversationAdapter
    private var confirmationSheet: com.google.android.material.bottomsheet.BottomSheetDialog? = null

    private var tts: SonioxTtsEngine? = null
    private lateinit var tokens: TokenProvider
    private lateinit var backend: JudeBackend

    /** Owns capture, the STT socket, the no-speech timeout, key retry, and dictation. */
    private lateinit var voiceCtl: VoiceTurnController

    /** The endpoint the engines were built with, so a Settings change applies without a restart. */
    private var enginesConnection: BackendConnection? = null

    /** File selected with the plus button; sent with the next typed or spoken turn. */
    private var pendingAttachment: ChatAttachment? = null

    /** Attachment ids with a download in flight, so repeated taps do not fetch twice. */
    private val downloadingAttachments = mutableSetOf<String>()

    private val pickAttachment =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) loadAttachment(uri)
        }

    private val messages = mutableListOf<Message>()
    private var nextMessageId = 0L
    private var streamingMessageId: Long? = null

    /** Local history id, sent to the backend as the conversation id. Initialized from the store. */
    private var activeConversationId: String = ConversationStore.INITIAL_ID

    /** Conversation that owns the reply currently streaming, even if the user switches away. */
    private var replyConversationId: String = ConversationStore.INITIAL_ID

    /** Invalidates late backend callbacks after the user switches or starts a new conversation. */
    private var turnGeneration = 0

    /**
     * Dictation uses the same Soniox engine but a separate mode: partials fill the composer and the
     * final segment is never sent as a voice turn.
     */

    /** Set when the assistant gesture arrives on the lock screen: talk only once the UI is shown. */
    private var voiceEntryPending = false

    private var awaitingReply = false
    private var replyComplete = true
    private var replyLanguage = "en"
    private val replyText = StringBuilder()
    private val replyBuffer = StringBuilder()

    /** `explicit` marks developer voice tests, which speak regardless of the readback setting. */
    private class SpeechItem(val text: String, val language: String, val explicit: Boolean)

    private val speechQueue = ArrayDeque<SpeechItem>()
    private var speechActive = false
    private var keyFetching = false
    private var prefetchedKey: String? = null

    private var state = AssistantState.IDLE

    /** Cached `/health` result; null until the first probe returns. */
    private var backendReachable: Boolean? = null

    /** True while the error on screen is the "laptop offline" block, so a probe can clear it. */
    private var offlineBlocked = false

    /** Label under the animated dots: Sending, Thinking, or a friendly tool status. */
    private var busyStatus = "Thinking"
    private var dots = 0
    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * Bottom-bar mode: true shows the text composer, false shows the orb. Only idle conversations
     * switch, so the stop control never disappears mid-reply.
     */
    private var textMode = false

    /** Gesture bookkeeping for the vertical mode toggle and the horizontal navigation swipes. */
    private var touchTracking = false
    private var touchDownX = 0f
    private var touchDownY = 0f
    private var touchDownTime = 0L
    private var touchStartedInInput = false

    /** Developer tests reopen once per intent, never again after a rotation. */
    private var devTestsShown = false

    private val thinkingDots = object : Runnable {
        override fun run() {
            if (state != AssistantState.SENDING && state != AssistantState.THINKING) return
            dots = (dots + 1) % 4
            binding.statusText.text = busyStatus + ".".repeat(dots)
            mainHandler.postDelayed(this, 340)
        }
    }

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

        applyWindowInsets()

        adapter = ConversationAdapter(judeSkin)
        adapter.onOpenAttachment = { attachment -> openAttachment(attachment) }
        binding.messages.layoutManager = LinearLayoutManager(this).apply { stackFromEnd = true }
        binding.messages.adapter = adapter
        binding.messages.itemAnimator = DefaultItemAnimator().apply {
            addDuration = 180
            changeDuration = 110
        }

        binding.emptyTitle.typeface = judeType.display
        binding.emptySubtitle.typeface = judeType.body
        binding.wordmark.typeface = judeType.display
        binding.emptySubtitle.setTextColor(judePalette.textSecondary)
        binding.partial.background = judeSkin.partial()
        binding.pendingAttachment.background = judeSkin.partial()
        binding.statusPill.background = judeSkin.pill()
        binding.statusDot.background = judeSkin.dot(judePalette.accentAlt)
        binding.statusText.setTextColor(judeSkin.statusTextColor)
        binding.inputFrame.background = judeSkin.input()

        // Restore the last active transcript before anything can write to the store again.
        binding.emptyState.alpha = 1f
        val conversation = ConversationStore.active(this)
        activeConversationId = conversation.id
        replyConversationId = conversation.id
        loadTranscript(conversation)

        applyGreeting()
        applyMode(text = false, animate = false)

        ensureEngines()

        binding.orb.setOnClickListener { onOrbTap() }
        binding.stopVoice.setOnClickListener { stopEverything() }
        binding.cancelTurn.setOnClickListener {
            binding.cancelTurn.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            cancelVoiceTurn()
        }
        binding.pauseTurn.setOnClickListener {
            binding.pauseTurn.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            togglePause()
        }
        binding.useText.setOnClickListener { editTranscriptAsText() }
        binding.attachOrb.setOnClickListener { chooseAttachment() }
        binding.attachComposer.setOnClickListener { chooseAttachment() }
        binding.removeAttachment.setOnClickListener { clearAttachment() }
        binding.burger.setOnClickListener { openConversationList() }
        binding.settings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        binding.send.setOnClickListener { sendTypedMessage() }
        binding.dictate.setOnClickListener { onDictateTap() }
        binding.input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = updateSendState()
        })
        updateSendState()

        binding.orb.contentDescription = "Talk"

        if (!backend.isConfigured) {
            showError("Backend not configured. Add the URL and token in Settings > Integrations.")
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    voiceCtl.listening -> stopListening()
                    state == AssistantState.ARMED || state == AssistantState.CONNECTING -> cancelVoiceTurn()
                    voiceCtl.dictating -> stopDictation()
                    awaitingReply || speechActive || speechQueue.isNotEmpty() -> stopEverything()
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        })

        devTestsShown = savedInstanceState?.getBoolean(KEY_DEV_TESTS_SHOWN) == true
        if (consumeDevTests(intent) && !devTestsShown) {
            binding.root.post {
                devTestsShown = true
                showDeveloperTests()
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
            if (awaitingReply) return@pullAll
            val conversation = ConversationStore.snapshot(this, activeConversationId)
                ?: return@pullAll
            loadTranscript(conversation)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (consumeDevTests(intent)) binding.root.post { showDeveloperTests() }
        if (consumeVoiceEntry(intent)) beginVoiceEntry()
    }

    /**
     * A voice entry comes from the system assistant gesture through [JudeSession]. It must open the
     * conversation in talk mode and start capture immediately, even if a turn was already active.
     */
    private fun beginVoiceEntry() {
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        applyMode(text = false, animate = false)
        // HyperOS does not let a third-party window sit above its lock screen: the activity is
        // resumed behind the keyguard and only the system assistant surface is visible. Ask the
        // keyguard to step aside; on a secure lock this becomes the unlock prompt instead, so the
        // turn waits for window focus instead of capturing audio behind the lock screen.
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (keyguard?.isKeyguardLocked == true) {
            voiceEntryPending = true
            keyguard.requestDismissKeyguard(this, null)
        } else {
            beginListeningAfterLayout()
        }
    }

    private fun beginListeningAfterLayout() {
        binding.root.post { startListening() }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && voiceEntryPending) {
            voiceEntryPending = false
            beginListeningAfterLayout()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_DEV_TESTS_SHOWN, devTestsShown)
    }

    /** One-shot extra from Settings: it must not survive a rotation. */
    private fun consumeDevTests(source: Intent?): Boolean {
        if (source?.getBooleanExtra(EXTRA_DEV_TESTS, false) != true) return false
        source.removeExtra(EXTRA_DEV_TESTS)
        return true
    }

    /** One-shot extra from the assistant session: it must not survive a rotation. */
    private fun consumeVoiceEntry(source: Intent?): Boolean {
        if (source?.getBooleanExtra(EXTRA_VOICE_ENTRY, false) != true) return false
        source.removeExtra(EXTRA_VOICE_ENTRY)
        return true
    }

    // ------------------------------------------------------------- window UI

    private fun applyWindowInsets() {
        binding.root.setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
            )
            val ime = insets.getInsets(WindowInsets.Type.ime())
            binding.header.updatePadding(top = bars.top + dp(10))
            // Lift the composer above the keyboard, but never below the system bars.
            binding.bottomBar.updatePadding(bottom = maxOf(bars.bottom, ime.bottom) + dp(16))
            insets
        }
        binding.root.requestApplyInsets()
    }

    private fun applyGreeting() {
        binding.emptyTitle.typeface = judeType.display
        binding.emptyTitle.textSize = judeSkin.greetingSize
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val part = when (hour) {
            in 5..11 -> "Good morning"
            in 12..17 -> "Good afternoon"
            else -> "Good evening"
        }
        binding.emptyTitle.text = "$part."
        binding.emptySubtitle.text = "Tap the orb, or swipe up to type."
    }

    // ------------------------------------------------------------ bottom mode

    /** Orb mode shows the orb and hint; text mode shows the composer and the keyboard. */
    private fun applyMode(text: Boolean, animate: Boolean) {
        textMode = text
        binding.orbRow.animate().cancel()
        binding.composer.animate().cancel()
        if (text) {
            binding.orbRow.visibility = View.GONE
            binding.composer.visibility = View.VISIBLE
            binding.composer.alpha = if (animate) 0f else 1f
            if (animate) binding.composer.animate().alpha(1f).setDuration(MODE_FADE_MS).start()
            binding.input.post {
                if (!textMode) return@post
                binding.input.requestFocus()
                (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
                    .showSoftInput(binding.input, InputMethodManager.SHOW_IMPLICIT)
            }
        } else {
            hideKeyboard()
            binding.composer.visibility = View.GONE
            binding.orbRow.visibility = View.VISIBLE
            binding.orbRow.alpha = if (animate) 0f else 1f
            if (animate) binding.orbRow.animate().alpha(1f).setDuration(MODE_FADE_MS).start()
            if (state == AssistantState.IDLE) binding.hint.text = idleHint()
        }
        updateOrbControls()
    }

    private fun toggleMode(): Boolean {
        // Only an idle or failed conversation may switch: SPEAKING owns the stop button and the
        // live audio states own the mic.
        if (state != AssistantState.IDLE && state != AssistantState.ERROR) return false
        if (voiceCtl.active || awaitingReply || speechActive || speechQueue.isNotEmpty()) {
            return false
        }
        applyMode(text = !textMode, animate = true)
        return true
    }

    // -------------------------------------------------------------- gestures

    /**
     * Swipes are observed here instead of in a child so the transcript keeps its normal scrolling
     * and taps: dispatch always passes the event through to the view hierarchy.
     */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchTracking = true
                touchDownX = ev.x
                touchDownY = ev.y
                touchDownTime = ev.eventTime
                touchStartedInInput = isInsideInput(ev.x, ev.y)
            }
            MotionEvent.ACTION_UP -> {
                if (touchTracking) {
                    touchTracking = false
                    onGestureUp(ev)
                }
            }
            MotionEvent.ACTION_CANCEL -> touchTracking = false
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun onGestureUp(ev: MotionEvent) {
        val width = binding.root.width
        if (width <= 0) return
        val dx = ev.x - touchDownX
        val dy = ev.y - touchDownY
        val duration = ev.eventTime - touchDownTime

        // Upward swipe from the bottom bar: orb <-> composer.
        val upDistance = -dy
        if (duration < VERTICAL_SWIPE_MS &&
            upDistance >= dp(VERTICAL_SWIPE_DP) &&
            upDistance > 1.2f * abs(dx) &&
            startedInBottomBar()
        ) {
            if (toggleMode()) {
                binding.root.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            }
            return
        }

        // Horizontal swipe across the content: new conversation, or the list.
        if (duration >= HORIZONTAL_SWIPE_MS) return
        if (abs(dx) < width * HORIZONTAL_SWIPE_FRACTION) return
        if (abs(dx) <= 1.6f * abs(dy)) return
        if (touchStartedInInput || hasTextSelection() || startedInComposer()) return
        binding.root.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        if (dx < 0) newConversation() else openConversationList()
    }

    /** Any upward swipe that starts on the bottom bar, including when the keyboard lifts it. */
    private fun startedInBottomBar(): Boolean = touchDownY >= yInWindow(binding.bottomBar)

    private fun startedInComposer(): Boolean {
        if (binding.composer.visibility != View.VISIBLE) return false
        return touchDownY >= yInWindow(binding.composer)
    }

    private fun yInWindow(view: View): Int {
        val location = IntArray(2)
        view.getLocationInWindow(location)
        return location[1]
    }

    private fun isInsideInput(x: Float, y: Float): Boolean {
        val input = binding.input
        if (binding.composer.visibility != View.VISIBLE) return false
        if (input.visibility != View.VISIBLE) return false
        val location = IntArray(2)
        input.getLocationInWindow(location)
        return x >= location[0] && x <= location[0] + input.width &&
            y >= location[1] && y <= location[1] + input.height
    }

    private fun hasTextSelection(): Boolean {
        val start = binding.input.selectionStart
        val end = binding.input.selectionEnd
        return start >= 0 && end >= 0 && start != end
    }

    private fun openConversationList() {
        startActivity(Intent(this, ConversationListActivity::class.java))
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
        if (!::voiceCtl.isInitialized) {
            voiceCtl = VoiceTurnController(this, tokens = { tokens }, callbacks = voiceCallbacks())
        }
        if (tts == null) tts = SonioxTtsEngine()
    }

    private fun voiceCallbacks(): VoiceTurnController.Callbacks = object : VoiceTurnController.Callbacks {
        override fun onState(state: AssistantState) = setState(state)

        override fun onLevel(level: Float) {
            if (state == AssistantState.ARMED ||
                state == AssistantState.CONNECTING ||
                state == AssistantState.LISTENING
            ) {
                binding.orb.setLevel(level)
            }
        }

        override fun onPartial(text: String) = updatePartial(text)

        override fun onDictationPartial(text: String) = applyDictationPartial(text)

        override fun onSegment(text: String, language: String) = onVoiceSegment(text, language)

        override fun onDictationFinished(merged: String?) = applyDictationResult(merged)

        override fun onDictationUi(active: Boolean) = setDictationUi(active)

        override fun onDictationFinishingUi() {
            binding.input.contentDescription = "Finishing dictation"
        }

        override fun onTranscribing() = setBusyStatus("Transcribing")

        override fun onNoSpeech() {
            binding.hint.text = "Nothing heard. Tap to speak."
        }

        override fun onError(message: String) = showError(message)

        override fun isReplyBusy(): Boolean = awaitingReply || speechActive
    }

    /** A final STT segment becomes a user turn with whatever attachment was pending. */
    private fun onVoiceSegment(text: String, language: String) {
        val attachment = pendingAttachment
        addMessage(fromUser = true, text = text, attachment = attachment?.toMeta())
        pushConversation(
            ConversationStore.appendUser(
                this,
                activeConversationId,
                text,
                attachment?.toMeta(),
            ),
        )
        clearAttachment()
        respond(text, language, attachment)
    }

    /**
     * Settings is the only place the endpoint changes. Rebuild the engines on return instead of
     * waiting for a process restart, but never while a turn or reply is in flight.
     */
    private fun refreshEnginesIfEndpointChanged() {
        if (!::backend.isInitialized) return
        val connection = BackendConfig(this).connection
        if (connection == enginesConnection) return
        if (voiceCtl.active || awaitingReply || speechActive || speechQueue.isNotEmpty()) return
        tokens = TokenProvider(connection.url, connection.token)
        backend = JudeBackend(connection.url, connection.token)
        enginesConnection = connection
        backendReachable = null
        if (connection.isConfigured && ActionSettings.actionsEnabled(this)) {
            DeviceBridgeService.start(this)
        }
    }

    // ------------------------------------------------------------- listening

    private fun onOrbTap() {
        binding.orb.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
        hideKeyboard()
        when (state) {
            AssistantState.PAUSED -> resumeListening()
            AssistantState.LISTENING -> stopListening()
            AssistantState.ARMED, AssistantState.CONNECTING -> cancelVoiceTurn()
            AssistantState.SENDING, AssistantState.THINKING, AssistantState.SPEAKING -> {
                stopEverything()
                startListening()
            }
            else -> startListening()
        }
    }

    /** Cancels a turn that has not reached the socket yet, including the waiting-for-speech state. */
    private fun cancelVoiceTurn() = voiceCtl.cancelTurn()

    /** Stops the microphone but keeps the Soniox socket and its transcript alive. */
    private fun pauseListening() = voiceCtl.pauseListening()

    private fun resumeListening() = voiceCtl.resumeListening()

    private fun togglePause() {
        when (state) {
            AssistantState.PAUSED -> resumeListening()
            AssistantState.LISTENING, AssistantState.ARMED, AssistantState.CONNECTING -> pauseListening()
            else -> Unit
        }
    }

    /** Stops the turn and drops the live transcript into the composer for editing. */
    private fun editTranscriptAsText() {
        val liveTurn = state == AssistantState.ARMED ||
            state == AssistantState.CONNECTING ||
            state == AssistantState.LISTENING ||
            state == AssistantState.PAUSED
        if (!liveTurn) return
        val transcript = binding.partial.text.toString().trim()
        val existing = binding.input.text.toString()
        cancelVoiceTurn()
        applyMode(text = true, animate = true)
        if (transcript.isNotEmpty()) {
            val merged = when {
                existing.isBlank() -> transcript
                existing.last().isWhitespace() -> existing + transcript
                else -> "$existing $transcript"
            }
            binding.input.setText(merged)
            binding.input.setSelection(merged.length)
        }
        EventLog.add("Voice transcript moved to composer")
    }

    // ---------------------------------------------------------- attachments

    private fun chooseAttachment() {
        try {
            pickAttachment.launch(arrayOf("image/*", "application/pdf", "text/*", "application/json"))
        } catch (e: Exception) {
            showError("No file picker available")
        }
    }

    /**
     * Reads the chosen document on a worker thread. The bytes are Base64 encoded once and kept in
     * memory only, so the phone never persists a copy and the backend can build a `data:` URL.
     */
    private fun loadAttachment(uri: Uri) {
        Thread {
            val result = runCatching { readAttachment(uri) }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                result.onSuccess { attachment ->
                    pendingAttachment = attachment
                    updateAttachmentUi()
                    updateSendState()
                }.onFailure { e ->
                    showError(e.message ?: "Could not read attachment")
                }
            }
        }.start()
    }

    private fun readAttachment(uri: Uri): ChatAttachment {
        var name = "attachment"
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (index >= 0) {
                        cursor.getString(index)?.takeIf { it.isNotBlank() }?.let { name = it }
                    }
                }
            }
        val mime = contentResolver.getType(uri) ?: "application/octet-stream"
        val input = contentResolver.openInputStream(uri)
            ?: throw IllegalArgumentException("Could not open attachment")
        val bytes = input.use { stream ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            var total = 0
            while (true) {
                val read = stream.read(buffer)
                if (read < 0) break
                total += read
                if (total > MAX_ATTACHMENT_BYTES) {
                    throw IllegalArgumentException("Attachment is too large (max 8 MB)")
                }
                out.write(buffer, 0, read)
            }
            out.toByteArray()
        }
        if (bytes.isEmpty()) throw IllegalArgumentException("The selected file is empty")
        return ChatAttachment(
            name = name.take(120),
            mime = mime,
            size = bytes.size.toLong(),
            base64 = Base64.encodeToString(bytes, Base64.NO_WRAP),
        )
    }

    /**
     * Opens the cached copy when one exists; otherwise downloads it once, then opens it. The bytes
     * are the only thing this screen ever writes to disk, under an id the backend already owns.
     */
    private fun openAttachment(attachment: AttachmentMeta) {
        val cached = AttachmentCache.existing(this, attachment)
        if (cached != null) {
            openCachedAttachment(cached, attachment)
            return
        }
        val target = AttachmentCache.fileFor(this, attachment)
        val id = attachment.id
        if (target == null || id == null) {
            Toast.makeText(this, "No stored copy of this file is available", Toast.LENGTH_SHORT).show()
            return
        }
        if (!downloadingAttachments.add(id)) return
        Toast.makeText(this, "Downloading…", Toast.LENGTH_SHORT).show()
        ensureEngines()
        backend.downloadAttachment(id, target) { result ->
            runOnUiThread {
                downloadingAttachments.remove(id)
                if (isFinishing || isDestroyed) return@runOnUiThread
                result.onSuccess {
                    val file = AttachmentCache.existing(this, attachment)
                    if (file == null) {
                        showError("Could not download attachment: the stored file is empty")
                    } else {
                        openCachedAttachment(file, attachment)
                    }
                }.onFailure { e ->
                    EventLog.add("Attachment download failed: ${e.message}")
                    showError("Could not download attachment: ${e.message}")
                }
            }
        }
    }

    /** Hands the cached file to an external viewer through a read-only FileProvider URI. */
    private fun openCachedAttachment(file: File, attachment: AttachmentMeta) {
        val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
        val mime = attachment.mime?.takeIf { it.isNotBlank() } ?: "application/octet-stream"
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        EventLog.add("Opening attachment ${AttachmentCache.displayName(attachment)}")
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            showError("No app can open this file")
        }
    }

    private fun updateAttachmentUi() {
        val attachment = pendingAttachment
        binding.pendingAttachment.visibility =
            if (attachment == null) View.GONE else View.VISIBLE
        binding.pendingAttachmentName.text = attachment?.name.orEmpty()
    }

    private fun clearAttachment() {
        pendingAttachment = null
        updateAttachmentUi()
        updateSendState()
    }

    /** Only the display metadata is stored with the transcript, never the file bytes. */
    private fun ChatAttachment.toMeta(): AttachmentMeta = AttachmentMeta(name, mime, size, id)

    private fun startListening() {
        voiceCtl.wantsDictation = false
        hideKeyboard()
        // A voice turn always wins: drop dictation and keep whatever the composer already holds.
        voiceCtl.cancelDictation()
        // A known-offline laptop cannot mint a speech key: say so before the user starts talking.
        if (backendReachable == false) {
            EventLog.add("Voice turn blocked: backend unreachable")
            showError("Laptop offline — start the backend, or swipe up to type")
            offlineBlocked = true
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

    private fun stopListening() = voiceCtl.stopListening()

    private fun updatePartial(text: String) {
        val trimmed = text.trim()
        binding.partial.text = trimmed
        binding.partial.visibility = if (trimmed.isEmpty()) View.GONE else View.VISIBLE
    }

    // -------------------------------------------------------------- composer

    private fun updateSendState() {
        val hasContent = binding.input.text.isNotBlank() || pendingAttachment != null
        binding.send.isEnabled = hasContent
        binding.send.alpha = if (hasContent) 1f else 0.4f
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

    private fun sendTypedMessage() {
        val text = binding.input.text.toString().trim()
        val attachment = pendingAttachment
        if (text.isEmpty() && attachment == null) return
        hideKeyboard()
        cancelDictation()
        // A typed turn interrupts an in-flight voice turn or spoken reply, like tapping the orb.
        if (voiceCtl.listening || awaitingReply || speechActive || speechQueue.isNotEmpty()) {
            stopEverything(setIdle = false)
        }
        binding.input.text?.clear()
        addMessage(fromUser = true, text = text, attachment = attachment?.toMeta())
        pushConversation(
            ConversationStore.appendUser(this, activeConversationId, text, attachment?.toMeta()),
        )
        clearAttachment()
        respond(text, typedLanguage(), attachment)
    }

    private fun hideKeyboard() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(binding.input.windowToken, 0)
        binding.input.clearFocus()
    }

    private fun onDictateTap() {
        binding.dictate.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
        if (voiceCtl.dictating) {
            stopDictation()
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
        if (backendReachable == false) {
            EventLog.add("Dictation blocked: backend unreachable")
            Toast.makeText(this, "Laptop offline — dictation needs the backend", Toast.LENGTH_SHORT).show()
            return
        }
        ensureEngines()
        hideKeyboard()
        // One audio session at a time: dictation replaces any voice turn or spoken reply.
        stopEverything()
        voiceCtl.startDictation(binding.input.text.toString())
    }

    private fun stopDictation() = voiceCtl.stopDictation()

    private fun applyDictationPartial(text: String) {
        val merged = voiceCtl.mergeDictation(text.trim())
        if (binding.input.text.toString() == merged) return
        binding.input.setText(merged)
        binding.input.setSelection(merged.length)
    }

    /** Writes the final dictation segment into the composer without sending anything. */
    private fun applyDictationResult(merged: String?) {
        if (merged != null) {
            binding.input.setText(merged)
            binding.input.setSelection(merged.length)
        }
        setDictationUi(false)
    }

    /** Hard stop for voice turns and lifecycle events; the composer keeps whatever text it has. */
    private fun cancelDictation() = voiceCtl.cancelDictation()

    private fun setDictationUi(active: Boolean) {
        binding.dictate.setImageResource(if (active) R.drawable.ic_stop else R.drawable.ic_mic)
        binding.dictate.contentDescription = if (active) "Stop dictation" else "Dictate a message"
        binding.input.contentDescription = if (active) "Dictating. Tap stop to finish." else "Message Jude"
        binding.input.setHint(if (active) "Listening… tap stop to finish" else "Message Jude")
    }

    // --------------------------------------------------------------- backend

    private fun respond(
        userText: String,
        language: String,
        attachment: ChatAttachment? = null,
    ) {
        if (attachment == null || !attachment.id.isNullOrBlank()) {
            respondNow(userText, language, attachment)
            return
        }
        // Store the file on the backend before the turn, so the transcript only needs its id.
        val generation = ++turnGeneration
        replyConversationId = activeConversationId
        replyLanguage = language
        replyText.setLength(0)
        replyBuffer.setLength(0)
        streamingMessageId = null
        awaitingReply = true
        replyComplete = false
        setState(AssistantState.SENDING)
        backend.uploadAttachment(attachment) { result ->
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (generation != turnGeneration || !awaitingReply) return@runOnUiThread
                result.onSuccess { id ->
                    val stored = attachment.copy(id = id)
                    pushConversation(
                        ConversationStore.setAttachmentId(this, replyConversationId, id),
                    )
                    updateUploadedAttachment(stored, replyConversationId)
                    respondNow(userText, language, stored)
                }.onFailure { e ->
                    awaitingReply = false
                    replyComplete = true
                    EventLog.add("Attachment upload failed: ${e.message}")
                    showError("Could not upload attachment: ${e.message}")
                    setState(AssistantState.IDLE)
                }
            }
        }
    }

    /** Replaces the local badge metadata once the upload returned a backend id. */
    private fun updateUploadedAttachment(attachment: ChatAttachment, conversationId: String) {
        if (conversationId != activeConversationId) return
        val index = messages.indexOfLast { it.fromUser }
        if (index < 0) return
        messages[index] = messages[index].copy(attachment = attachment.toMeta())
        submitMessages()
    }

    private fun respondNow(
        userText: String,
        language: String,
        attachment: ChatAttachment? = null,
    ) {
        val generation = ++turnGeneration
        replyConversationId = activeConversationId
        replyLanguage = language
        replyText.setLength(0)
        replyBuffer.setLength(0)
        streamingMessageId = null
        awaitingReply = true
        replyComplete = false
        setState(AssistantState.SENDING)

        backend.chat(conversationId(), userText, attachment, language, object : JudeBackend.Listener {
            override fun onStart() = runOnUiThread {
                if (generation != turnGeneration || !awaitingReply) return@runOnUiThread
                setState(AssistantState.THINKING)
            }

            override fun onTool(name: String, running: Boolean) = runOnUiThread {
                if (generation != turnGeneration || !awaitingReply) return@runOnUiThread
                showToolStatus(name, running)
            }

            override fun onDelta(delta: String) = runOnUiThread {
                if (generation != turnGeneration || !awaitingReply) return@runOnUiThread
                replyText.append(delta)
                replyBuffer.append(delta)
                val bubble = streamingMessageId
                if (bubble == null) {
                    streamingMessageId = addMessage(fromUser = false, text = replyText.toString())
                } else {
                    updateMessage(bubble, replyText.toString())
                }
                flushSentences(force = false)
            }

            override fun onDone(text: String) = runOnUiThread {
                if (generation != turnGeneration) return@runOnUiThread
                finishReply(text)
            }

            override fun onCancelled(text: String) = runOnUiThread {
                if (generation != turnGeneration) return@runOnUiThread
                cancelSpeech()
                finishReply(text)
                if (state != AssistantState.LISTENING) setState(AssistantState.IDLE)
            }

            override fun onError(message: String) = runOnUiThread {
                if (generation != turnGeneration) return@runOnUiThread
                awaitingReply = false
                replyComplete = true
                EventLog.add("Chat error: $message")
                showError("Could not reach the assistant: $message")
            }
        })
    }

    private fun finishReply(text: String) {
        if (replyText.isEmpty() && text.isNotEmpty()) replyText.append(text)
        flushSentences(force = true)
        awaitingReply = false
        replyComplete = true
        if (streamingMessageId == null && replyText.isNotBlank()) {
            addMessage(fromUser = false, text = replyText.toString())
        } else if (streamingMessageId != null) {
            updateMessage(streamingMessageId!!, replyText.toString())
        }
        // One write per turn: streaming deltas only touch the UI.
        pushConversation(
            ConversationStore.upsertAssistant(this, replyConversationId, replyText.toString()),
        )
        if (!speechActive && speechQueue.isEmpty() && state != AssistantState.LISTENING) {
            setState(AssistantState.IDLE)
        }
    }

    private fun newConversation() {
        turnGeneration++
        cancelDictation()
        stopEverything()
        clearAttachment()
        val current = ConversationStore.active(this)
        // Swiping left on an untouched thread keeps it: no stack of empty conversations and no
        // wasted backend session. The transcript is still reset so any stale bubble disappears.
        if (current.messages.isEmpty()) {
            activeConversationId = current.id
            replyConversationId = current.id
            replyText.setLength(0)
            loadTranscript(current)
            applyGreeting()
            binding.emptyState.animate().alpha(1f).setDuration(180).start()
            setState(AssistantState.IDLE)
            return
        }
        // A fresh id gets its own backend session on its first prompt; the old one is kept intact.
        val conversation = ConversationStore.create(this)
        pushConversation(conversation)
        activeConversationId = conversation.id
        replyConversationId = conversation.id
        replyText.setLength(0)
        loadTranscript(conversation)
        applyGreeting()
        binding.emptyState.animate().alpha(1f).setDuration(180).start()
        setState(AssistantState.IDLE)
    }

    /** Switches to a stored conversation chosen on the list screen. */
    private fun selectConversation(id: String) {
        if (id == activeConversationId) return
        val conversation = ConversationStore.list(this).firstOrNull { it.id == id } ?: return
        turnGeneration++
        cancelDictation()
        stopEverything()
        clearAttachment()
        ConversationStore.select(this, id)
        activeConversationId = id
        replyConversationId = id
        replyText.setLength(0)
        loadTranscript(conversation)
        setState(AssistantState.IDLE)
    }

    /** Direct transcript load: never calls the persisting addMessage path. */
    private fun loadTranscript(conversation: Conversation) {
        messages.clear()
        nextMessageId = 0
        for (stored in conversation.messages) {
            messages.add(
                Message(
                    id = nextMessageId++,
                    fromUser = stored.fromUser,
                    text = stored.text,
                    chip = stored.chip?.let { ActionChip(it.text, it.ok, it.detail) },
                    attachment = stored.attachment,
                ),
            )
        }
        streamingMessageId = null
        // Opening or switching conversations always starts at the newest message.
        submitMessages(follow = true)
    }

    // --------------------------------------------------------------- speaking

    private fun spokenRepliesEnabled(): Boolean = VoiceSettings.spokenReplies(this)

    private fun flushSentences(force: Boolean) {
        val text = replyBuffer.toString()
        var start = 0
        for (i in text.indices) {
            val ch = text[i]
            if (ch == '.' || ch == '!' || ch == '?' || ch == '\n' || ch == '…') {
                val sentence = text.substring(start, i + 1).trim()
                if (sentence.count { it.isLetterOrDigit() } >= 2) {
                    enqueueSpeech(sentence, replyLanguage)
                    start = i + 1
                }
            }
        }
        val rest = text.substring(start)
        replyBuffer.setLength(0)
        if (force) {
            if (rest.count { it.isLetterOrDigit() } >= 2) enqueueSpeech(rest.trim(), replyLanguage)
        } else {
            replyBuffer.append(rest)
        }
    }

    private fun enqueueSpeech(text: String, language: String, explicit: Boolean = false) {
        if (text.isBlank()) return
        if (!explicit && !spokenRepliesEnabled()) return
        speechQueue.addLast(SpeechItem(text, language, explicit))
        pumpSpeech()
    }

    private fun pumpSpeech() {
        if (speechActive || keyFetching || voiceCtl.listening) return
        // A reply queued before the setting changed must not fetch a key or speak.
        while (speechQueue.isNotEmpty() && !speechQueue.first().explicit && !spokenRepliesEnabled()) {
            speechQueue.removeFirst()
        }
        if (speechQueue.isEmpty()) return
        val item = speechQueue.removeFirst()
        val prefetched = prefetchedKey
        if (prefetched != null) {
            prefetchedKey = null
            startSpeech(item, prefetched)
            return
        }
        keyFetching = true
        tokens.fetch("tts") { result ->
            runOnUiThread {
                keyFetching = false
                result.onSuccess { startSpeech(item, it) }.onFailure { e ->
                    showError(voiceKeyError(e))
                    pumpSpeech()
                }
            }
        }
    }

    private fun startSpeech(item: SpeechItem, key: String) {
        speechActive = true
        setState(AssistantState.SPEAKING)
        prefetchNextKey()
        tts?.speak(item.text, item.language, key, object : SonioxTtsEngine.Listener {
            override fun onSpeakingStarted() = runOnUiThread {
                if (!voiceCtl.listening) setState(AssistantState.SPEAKING)
            }

            override fun onFinished() = runOnUiThread {
                speechActive = false
                onSpeechIdle()
            }

            override fun onError(message: String) = runOnUiThread {
                speechActive = false
                EventLog.add("TTS error: $message")
                onSpeechIdle()
            }
        })
    }

    private fun prefetchNextKey() {
        if (speechQueue.isEmpty() || prefetchedKey != null || keyFetching) return
        keyFetching = true
        tokens.fetch("tts") { result ->
            runOnUiThread {
                keyFetching = false
                result.onSuccess {
                    prefetchedKey = it
                    if (!speechActive) pumpSpeech()
                }.onFailure {
                    if (!speechActive) pumpSpeech()
                }
            }
        }
    }

    private fun onSpeechIdle() {
        if (speechQueue.isNotEmpty()) {
            pumpSpeech()
            return
        }
        if (replyComplete && !voiceCtl.listening && state == AssistantState.SPEAKING) setState(AssistantState.IDLE)
    }

    private fun cancelSpeech() {
        speechQueue.clear()
        prefetchedKey = null
        tts?.stop()
        speechActive = false
    }

    private fun stopEverything(setIdle: Boolean = true) {
        voiceCtl.stopCaptureForInterrupt()
        speechQueue.clear()
        prefetchedKey = null
        tts?.stop()
        speechActive = false
        replyBuffer.setLength(0)
        awaitingReply = false
        replyComplete = true
        if (::backend.isInitialized) backend.cancel(conversationId())
        updatePartial("")
        val bubble = streamingMessageId
        if (bubble != null && replyText.isNotBlank()) updateMessage(bubble, replyText.toString())
        streamingMessageId = null
        if (setIdle) setState(AssistantState.IDLE)
    }

    // ------------------------------------------------------------- transcript

    private fun addMessage(
        fromUser: Boolean,
        text: String,
        chip: ActionChip? = null,
        attachment: AttachmentMeta? = null,
    ): Long {
        val message = Message(nextMessageId++, fromUser, text, chip, attachment)
        messages.add(message)
        submitMessages()
        return message.id
    }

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
        addMessage(fromUser = false, text = "", chip = chip)
        // Persist the badge with the transcript so it survives a restart, like text turns do.
        val target = if (awaitingReply) replyConversationId else activeConversationId
        pushConversation(
            ConversationStore.appendChip(this, target, chip.text, chip.ok, chip.detail),
        )
    }

    private fun updateMessage(id: Long, text: String) {
        val index = messages.indexOfFirst { it.id == id }
        if (index < 0) return
        messages[index] = messages[index].copy(text = text)
        submitMessages()
    }

    /**
     * Publishes the in-memory transcript to the adapter. [follow] is read before submitting
     * because ListAdapter diffs asynchronously: only the committed list describes where the user is.
     */
    private fun submitMessages(follow: Boolean = isPinnedToBottom()) {
        adapter.submitList(messages.toList()) {
            if (follow) scrollToNewestMessage()
        }
        binding.emptyState.animate()
            .alpha(if (messages.isEmpty()) 1f else 0f)
            .setDuration(160)
            .start()
    }

    private fun isPinnedToBottom(): Boolean {
        val layoutManager = binding.messages.layoutManager as? LinearLayoutManager ?: return true
        return TranscriptScrollPolicy.shouldFollow(
            lastVisiblePosition = layoutManager.findLastVisibleItemPosition(),
            itemCount = adapter.itemCount,
        )
    }

    /** Called after the diff commit; the post lets the new rows lay out before scrolling. */
    private fun scrollToNewestMessage() {
        binding.messages.post {
            val count = adapter.itemCount
            if (count > 0) binding.messages.scrollToPosition(count - 1)
        }
    }

    // ---------------------------------------------------------------- states

    /** Idle guidance matches what the app can actually do right now. */
    private fun idleHint(): String =
        if (backendReachable == false) {
            "Laptop offline · tap to type"
        } else {
            "Tap to speak · swipe up to type"
        }

    /** Probes `/health` so the idle hint and the orb reflect a stopped backend before speech. */
    private fun probeBackend() {
        if (!::backend.isInitialized) return
        backend.probe { reachable ->
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                val changed = backendReachable != reachable
                backendReachable = reachable
                if (changed) {
                    EventLog.add(if (reachable) "Backend reachable" else "Backend unreachable")
                }
                when {
                    state == AssistantState.IDLE && changed -> setState(AssistantState.IDLE)
                    reachable && offlineBlocked && state == AssistantState.ERROR -> setState(AssistantState.IDLE)
                }
            }
        }
    }

    private fun setState(newState: AssistantState) {
        state = newState
        binding.orb.state = newState
        mainHandler.removeCallbacks(thinkingDots)
        binding.hint.setTextColor(judePalette.textMuted)
        when (newState) {
            AssistantState.IDLE -> {
                binding.hint.text = idleHint()
                offlineBlocked = false
                setPill(null)
                updatePartial("")
            }
            AssistantState.ARMED -> {
                // Capture is already live: rings react to the mic before any key fetch or socket.
                binding.hint.text = "Speak · tap to cancel"
                setPill(null)
            }
            AssistantState.CONNECTING -> {
                binding.hint.text = "Tap to cancel"
                setPill("Connecting")
            }
            AssistantState.LISTENING -> {
                binding.hint.text = if (VoiceSettings.autoSend(this)) {
                    "Pause to send · tap to finish"
                } else {
                    "Tap to send"
                }
                setPill(null)
            }
            AssistantState.PAUSED -> {
                binding.hint.text = "Paused · tap orb to resume"
                setPill(null)
            }
            AssistantState.SENDING -> {
                binding.hint.text = "Tap to interrupt"
                setBusyStatus("Sending")
            }
            AssistantState.THINKING -> {
                binding.hint.text = "Tap to interrupt"
                setBusyStatus("Thinking")
            }
            AssistantState.SPEAKING -> {
                binding.hint.text = "Tap to interrupt"
                setPill("Speaking")
            }
            AssistantState.ERROR -> {
                setPill(null)
            }
        }
        binding.orb.contentDescription = when (newState) {
            AssistantState.LISTENING -> "Stop listening"
            AssistantState.PAUSED -> "Resume listening"
            AssistantState.ARMED, AssistantState.CONNECTING -> "Cancel voice turn"
            AssistantState.SENDING, AssistantState.THINKING -> "Interrupt the assistant"
            AssistantState.SPEAKING -> "Talk to the assistant"
            else -> "Talk"
        }
        updateOrbControls()
    }

    /**
     * One action per orb slot: cancel/pause during a voice turn, stop during playback, and the
     * attachment button only when the left slot is free.
     */
    private fun updateOrbControls() {
        val voiceTurn = state == AssistantState.ARMED ||
            state == AssistantState.CONNECTING ||
            state == AssistantState.LISTENING ||
            state == AssistantState.PAUSED
        binding.cancelTurn.visibility = if (voiceTurn) View.VISIBLE else View.GONE
        binding.pauseTurn.visibility = if (voiceTurn) View.VISIBLE else View.GONE
        binding.pauseTurn.setImageResource(
            if (state == AssistantState.PAUSED) R.drawable.ic_play else R.drawable.ic_pause,
        )
        binding.pauseTurn.contentDescription =
            if (state == AssistantState.PAUSED) "Resume listening" else "Pause listening"
        binding.stopVoice.visibility = if (state == AssistantState.SPEAKING) View.VISIBLE else View.GONE
        binding.attachOrb.visibility = if (voiceTurn || state == AssistantState.SPEAKING || textMode) {
            View.GONE
        } else {
            View.VISIBLE
        }
        binding.useText.visibility = if (voiceTurn) View.VISIBLE else View.GONE
        binding.orb.alpha = if (state == AssistantState.PAUSED) 0.55f else 1f
    }

    /** Changes the animated busy label without touching the orb, hint, or control visibility. */
    private fun setBusyStatus(label: String) {
        busyStatus = label
        dots = 0
        binding.statusText.text = label
        setPill(label)
        mainHandler.removeCallbacks(thinkingDots)
        mainHandler.post(thinkingDots)
    }

    /**
     * A running tool replaces "Thinking" with a friendly label; finishing returns to "Thinking"
     * only while the turn is still reasoning, never over a terminal or speaking state.
     */
    private fun showToolStatus(name: String, running: Boolean) {
        if (state != AssistantState.THINKING) return
        setBusyStatus(if (running) ToolStatus.label(name) ?: "Thinking" else "Thinking")
    }

    private fun setPill(text: String?) {
        if (text == null) {
            binding.statusPill.visibility = View.GONE
            return
        }
        binding.statusText.text = text
        if (binding.statusPill.visibility != View.VISIBLE) {
            binding.statusPill.visibility = View.VISIBLE
            binding.statusPill.alpha = 0f
            binding.statusPill.animate().alpha(1f).setDuration(140).start()
        }
    }

    private fun showError(message: String) {
        voiceCtl.abort()
        offlineBlocked = false
        awaitingReply = false
        replyComplete = true
        cancelSpeech()
        state = AssistantState.ERROR
        binding.orb.state = AssistantState.ERROR
        mainHandler.removeCallbacks(thinkingDots)
        binding.hint.setTextColor(judePalette.danger)
        binding.hint.text = message
        setPill(null)
        updateOrbControls()
        EventLog.add(message)
    }

    // ----------------------------------------------------------- dev helpers

    private fun showDeveloperTests() {
        val options = arrayOf(
            "Speak test phrase",
            "Speak long test (playback)",
            "Loopback test (English)",
            "Loopback test (magyar)",
        )
        AlertDialog.Builder(this)
            .setTitle("Developer tests")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> speakTest("Hello, this is Jude speaking. Can you hear me?", "en")
                    1 -> speakTest(
                        "This is a longer playback test. It has several sentences, so it takes about ten seconds. " +
                            "If the audio stops before the last word, playback is being truncated.",
                        "en",
                    )
                    2 -> runLoopbackTest("Hello Jude, this is a microphone and speech test.", "en")
                    3 -> runLoopbackTest("Szia Jude, ez egy mikrofon és beszédteszt.", "hu")
                }
            }
            .setNegativeButton("Close", null)
            .show()
            .also { judeSkin.applyDialog(it) }
    }

    private fun speakTest(text: String, language: String) {
        ensureEngines()
        replyLanguage = language
        replyComplete = true
        awaitingReply = false
        enqueueSpeech(text, language, explicit = true)
    }

    private fun runLoopbackTest(phrase: String, language: String) {
        ensureEngines()
        replyLanguage = language
        startListening()
        mainHandler.postDelayed({
            playPhraseOnly(phrase, language)
        }, 1500)
        mainHandler.postDelayed({
            if (voiceCtl.listening) stopListening()
        }, 7000)
    }

    /** Plays a phrase without touching conversation state, so STT can listen to it. */
    private fun playPhraseOnly(text: String, language: String) {
        tokens.fetch("tts") { result ->
            runOnUiThread {
                result.onSuccess { key ->
                    tts?.speak(text, language, key, object : SonioxTtsEngine.Listener {
                        override fun onSpeakingStarted() = Unit
                        override fun onFinished() = Unit
                        override fun onError(message: String) {
                            EventLog.add("Loopback TTS error: $message")
                        }
                    })
                }.onFailure { e -> showError("Voice key: ${e.message}") }
            }
        }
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
        ActionEvents.listener = { event -> onActionEvent(event) }
        // Returning from settings with readback now off: stop the current sentence, settle.
        if (!spokenRepliesEnabled() && (speechActive || state == AssistantState.SPEAKING)) {
            cancelSpeech()
            if (!voiceCtl.listening) setState(AssistantState.IDLE)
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
        confirmationSheet?.dismiss()
        confirmationSheet = null
        ActionEvents.listener = null
        mainHandler.removeCallbacks(backendProbe)
        voiceCtl.onPauseCapture()
        cancelDictation()
        super.onPause()
    }

    // --------------------------------------------------------- confirmations

    override fun showConfirmation(request: ConfirmationRequest, onResult: (Boolean) -> Unit) {
        confirmationSheet?.dismiss()
        val sheet = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val view = layoutInflater.inflate(R.layout.sheet_confirmation, null)
        sheet.setContentView(view)
        sheet.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            ?.setBackgroundColor(Color.TRANSPARENT)
        sheet.setCancelable(false)

        ConfirmationSheet.populate(view, request)
        judeSkin.applyConfirmation(view)

        // Long requests scroll inside the sheet so the Allow / Cancel row stays visible.
        view.findViewById<MaxHeightScrollView>(R.id.confirmScroll).maxHeight =
            (resources.displayMetrics.heightPixels - dp(320)).coerceAtLeast(dp(220))

        // The sheet starts expanded, can be dragged down to a small header, and never dismisses
        // by drag: the decision stays pending until the user taps Allow or Cancel.
        val behavior = sheet.behavior
        behavior.isFitToContents = true
        behavior.isHideable = false
        behavior.skipCollapsed = false
        behavior.peekHeight = dp(96)
        view.findViewById<View>(R.id.confirmHandle).setOnClickListener {
            behavior.state =
                if (behavior.state == com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_COLLAPSED) {
                    com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
                } else {
                    com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_COLLAPSED
                }
        }

        var answered = false
        fun answer(allowed: Boolean) {
            if (answered) return
            answered = true
            onResult(allowed)
            sheet.dismiss()
        }
        view.findViewById<View>(R.id.confirmAllow).setOnClickListener { answer(true) }
        view.findViewById<View>(R.id.confirmCancel).setOnClickListener { answer(false) }
        sheet.setOnDismissListener {
            if (confirmationSheet === sheet) confirmationSheet = null
            if (!answered) {
                answered = true
                onResult(false)
            }
        }
        confirmationSheet = sheet
        sheet.show()
        behavior.state = com.google.android.material.bottomsheet.BottomSheetBehavior.STATE_EXPANDED
    }

    override fun dismissConfirmation() {
        confirmationSheet?.dismiss()
        confirmationSheet = null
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
        tts?.stop()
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
            showError("Microphone permission is required.")
        }
    }

    private fun conversationId(): String = activeConversationId

    companion object {
        const val EXTRA_DEV_TESTS = "dev_tests"
        const val EXTRA_VOICE_ENTRY = "voice_entry"
        private const val KEY_DEV_TESTS_SHOWN = "dev_tests_shown"
        private const val REQUEST_MIC = 11
        /** How often the visible screen re-probes `/health` for the offline hint. */
        private const val PROBE_INTERVAL_MS = 15_000L
        private const val MODE_FADE_MS = 160L
        private const val VERTICAL_SWIPE_DP = 56
        private const val VERTICAL_SWIPE_MS = 800L
        private const val HORIZONTAL_SWIPE_MS = 700L
        private const val HORIZONTAL_SWIPE_FRACTION = 0.22f
        private const val MAX_ATTACHMENT_BYTES = 8 * 1024 * 1024
    }
}

