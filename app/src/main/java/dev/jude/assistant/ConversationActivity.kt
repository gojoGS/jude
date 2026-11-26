package dev.jude.assistant

import android.Manifest
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Context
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
import android.webkit.MimeTypeMap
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

    private var stt: SonioxSttEngine? = null
    private var tts: SonioxTtsEngine? = null
    private lateinit var tokens: TokenProvider
    private lateinit var backend: JudeBackend
    private var connectionGeneration = -1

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

    /**
     * When regenerating, the assistant turn's position from the end, so the store rewrites that
     * turn instead of appending a second reply.
     */
    private var replaceAssistantOrdinal: Int? = null

    /** Local history id, sent to the backend as the conversation id. Initialized from the store. */
    private var activeConversationId: String = ConversationStore.INITIAL_ID

    /** Conversation that owns the reply currently streaming, even if the user switches away. */
    private var replyConversationId: String = ConversationStore.INITIAL_ID

    /** Invalidates late backend callbacks after the user switches or starts a new conversation. */
    private var turnGeneration = 0

    private var listening = false

    /** Capture is stopped, but the Soniox session stays open so resuming continues the turn. */
    private var paused = false

    /** True once capture opened the gate for this turn (VAD or immediate when the gate is off). */
    private var speechStarted = false

    private var voice: VoiceCapture? = null

    /**
     * Dictation uses the same Soniox engine but a separate mode: partials fill the composer and the
     * final segment is never sent as a voice turn.
     */
    private var dictating = false
    private var dictationFinalizing = false
    private var dictationEngineStarted = false
    private var dictationGeneration = 0
    private var dictationBase = ""

    /** Set while the system microphone prompt is open, so the grant resumes the right action. */
    private var wantsDictation = false

    /** Set when the assistant gesture arrives on the lock screen: talk only once the UI is shown. */
    private var voiceEntryPending = false

    private var awaitingReply = false
    private var replyComplete = true
    private var replyLanguage = "en"
    private val replyText = StringBuilder()
    private val replyBuffer = StringBuilder()

    /** Usage of the turn being streamed; attached to the reply and never spoken. */
    private var pendingTurnUsage: TurnUsage? = null

    /** `explicit` marks developer voice tests, which speak regardless of the readback setting. */
    private class SpeechItem(val text: String, val language: String, val explicit: Boolean)

    private val speechQueue = ArrayDeque<SpeechItem>()
    private var speechActive = false
    private var keyFetching = false
    private var prefetchedKey: String? = null

    private enum class UiState {
        IDLE,

        /** Mic is hot and the VAD is waiting for speech: no network work has started yet. */
        ARMED,
        CONNECTING,
        LISTENING,
        PAUSED,
        SENDING,
        THINKING,
        SPEAKING,
        ERROR,
    }

    private var state = UiState.IDLE

    /** Cached `/health` result; null until the first probe returns. */
    private var backendReachable: Boolean? = null

    /** Bumped per voice turn so a late key fetch can never touch a newer turn. */
    private var voiceTurn = 0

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
            if (state != UiState.SENDING && state != UiState.THINKING) return
            dots = (dots + 1) % 4
            binding.statusText.text = busyStatus + ".".repeat(dots)
            mainHandler.postDelayed(this, 340)
        }
    }

    /** Safety net when the stream never delivers a final segment after the mic is stopped. */
    private val dictationFallback = Runnable {
        if (dictating && dictationFinalizing) finishDictation(null)
    }

    /**
     * Gate mode only: a tap followed by silence must not hold the mic or contact Soniox forever.
     * Cancelled as soon as speech is detected or the user stops the turn.
     */
    private val noSpeechTimeout = Runnable {
        if (!listening || speechStarted) return@Runnable
        listening = false
        voice?.stop()
        binding.orb.setLevel(0f)
        updatePartial("")
        setState(UiState.IDLE)
        binding.hint.text = "Nothing heard. Tap to speak."
        EventLog.add("No speech detected, capture stopped")
    }

    /**
     * One retry of the speech-key fetch. The mic keeps buffering into the pre-roll while this is
     * pending, so a dropped backend connection of a second or two costs nothing.
     */
    private val keyRetry = Runnable {
        if (listening && speechStarted && !paused) fetchSttKey(attempt = 1, turn = voiceTurn)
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
        adapter.onRegenerate = { messageId -> regenerateReply(messageId) }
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
        binding.statusText.setTextColor(
            if (ThemeStore.current(this) == JudeTheme.SUBMARINE) {
                judePalette.userText
            } else {
                judePalette.textSecondary
            },
        )
        binding.inputFrame.background = judeSkin.input()

        // A briefing notification names its own conversation; select it before the transcript load.
        consumeConversationTarget(intent)?.let { ConversationStore.select(this, it) }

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
        binding.share.setOnClickListener { shareTranscript() }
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

        // A capture or a share that launched this screen stages a draft; never send it.
        consumeStagedContent(intent)

        if (!backend.isConfigured) {
            showError("Not paired. Open Settings → Connection and pair with your laptop.")
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    listening -> stopListening()
                    state == UiState.ARMED || state == UiState.CONNECTING -> cancelVoiceTurn()
                    dictating -> stopDictation()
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
        consumeConversationTarget(intent)?.let(::openConversationTarget)
        if (consumeVoiceEntry(intent)) beginVoiceEntry()
        consumeStagedContent(intent)
    }

    /** Switches to the conversation a briefing notification points at, if it is not open already. */
    private fun openConversationTarget(id: String) {
        if (id == activeConversationId) return
        ConversationStore.select(this, id)
        selectConversation(id)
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

    /** One-shot conversation target from a briefing notification; consumed so rotation is plain. */
    private fun consumeConversationTarget(source: Intent?): String? {
        val id = source?.getStringExtra(EXTRA_CONVERSATION_ID)?.takeIf { it.isNotBlank() }
            ?: return null
        source.removeExtra(EXTRA_CONVERSATION_ID)
        return id
    }

    /** One-shot voice entry from the assistant session, tile, widget or shortcut. */
    private fun consumeVoiceEntry(source: Intent?): Boolean {
        val requested = VoiceEntry.isVoiceEntry(
            action = source?.action,
            voiceEntryExtra = source?.getBooleanExtra(EXTRA_VOICE_ENTRY, false) == true,
        )
        if (!requested) return false
        source?.removeExtra(EXTRA_VOICE_ENTRY)
        // Clear the action too, so a rotation or a later plain launch cannot re-enter voice mode.
        source?.setAction(null)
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
        binding.emptyTitle.textSize = when (ThemeStore.current(this)) {
            JudeTheme.SUBMARINE -> 27f
            JudeTheme.SEVEN_INCH -> 25f
            else -> 23f
        }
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
    private fun applyMode(text: Boolean, animate: Boolean, focusInput: Boolean = true) {
        textMode = text
        binding.orbRow.animate().cancel()
        binding.composer.animate().cancel()
        if (text) {
            binding.orbRow.visibility = View.GONE
            binding.composer.visibility = View.VISIBLE
            binding.composer.alpha = if (animate) 0f else 1f
            if (animate) binding.composer.animate().alpha(1f).setDuration(MODE_FADE_MS).start()
            if (focusInput) {
                binding.input.post {
                    if (!textMode) return@post
                    binding.input.requestFocus()
                    (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
                        .showSoftInput(binding.input, InputMethodManager.SHOW_IMPLICIT)
                }
            }
        } else {
            hideKeyboard()
            binding.composer.visibility = View.GONE
            binding.orbRow.visibility = View.VISIBLE
            binding.orbRow.alpha = if (animate) 0f else 1f
            if (animate) binding.orbRow.animate().alpha(1f).setDuration(MODE_FADE_MS).start()
            if (state == UiState.IDLE) binding.hint.text = idleHint()
        }
        updateOrbControls()
    }

    private fun toggleMode(): Boolean {
        // Only an idle or failed conversation may switch: SPEAKING owns the stop button and the
        // live audio states own the mic.
        if (state != UiState.IDLE && state != UiState.ERROR) return false
        if (listening || dictating || awaitingReply || speechActive || speechQueue.isNotEmpty()) {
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
        // Read the store first: a first-run build-config migration bumps the generation itself.
        val connection = BackendPairing.connection(this)
        val generation = BackendPairing.generation
        if (generation != connectionGeneration) {
            connectionGeneration = generation
            tokens = TokenProvider(connection)
            backend = JudeBackend(connection)
            prefetchedKey = null
        }
        if (voice == null) {
            voice = VoiceCapture(this, object : VoiceCapture.Listener {
                override fun onLevel(level: Float) = runOnUiThread {
                    if (state == UiState.ARMED ||
                        state == UiState.CONNECTING ||
                        state == UiState.LISTENING
                    ) {
                        binding.orb.setLevel(level)
                    }
                }

                override fun onSpeechStart() = runOnUiThread { onSpeechDetected() }

                override fun onError(message: String) = runOnUiThread {
                    if (listening || dictating) showError(message)
                }
            })
        }
        if (stt == null) {
            stt = SonioxSttEngine(object : SonioxSttEngine.Listener {
                override fun onPartial(text: String) = runOnUiThread {
                    if (dictating) applyDictationPartial(text) else updatePartial(text)
                }

                override fun onOpen() = runOnUiThread {
                    // The socket is configured: flush the pre-roll, oldest frame first.
                    when {
                        dictating -> attachVoice()
                        listening -> {
                            // A paused turn stays paused; resume attaches the fresh capture.
                            if (!paused) {
                                setState(UiState.LISTENING)
                                attachVoice()
                            }
                        }
                    }
                }

                override fun onSegment(text: String, language: String) = runOnUiThread {
                    if (dictating) {
                        // Dictation: the final transcript goes into the composer, never the agent.
                        finishDictation(text)
                        return@runOnUiThread
                    }
                    paused = false
                    mainHandler.removeCallbacks(noSpeechTimeout)
                    speechStarted = false
                    voice?.stop()
                    listening = false
                    stt?.cancel()
                    updatePartial("")
                    val attachment = pendingAttachment
                    addMessage(fromUser = true, text = text, attachment = attachment?.toMeta())
                    ConversationStore.appendUser(
                        this@ConversationActivity,
                        activeConversationId,
                        text,
                        attachment?.toMeta(),
                    )
                    clearAttachment()
                    respond(text, language, attachment)
                }

                override fun onClosed() = runOnUiThread {
                    paused = false
                    mainHandler.removeCallbacks(noSpeechTimeout)
                    speechStarted = false
                    voice?.stop()
                    binding.orb.setLevel(0f)
                    if (dictating) {
                        finishDictation(null)
                        return@runOnUiThread
                    }
                    if (listening) {
                        listening = false
                        updatePartial("")
                        setState(UiState.IDLE)
                    } else if (!awaitingReply && !speechActive) {
                        setState(UiState.IDLE)
                    }
                }

                override fun onError(message: String) = runOnUiThread {
                    paused = false
                    mainHandler.removeCallbacks(noSpeechTimeout)
                    speechStarted = false
                    voice?.stop()
                    if (dictating) {
                        finishDictation(null)
                        showError("Speech error: $message")
                        return@runOnUiThread
                    }
                    listening = false
                    updatePartial("")
                    showError("Speech error: $message")
                }
            })
        }
        if (tts == null) tts = SonioxTtsEngine()
    }

    private fun attachVoice() {
        voice?.attach { frame -> stt?.sendAudio(frame) ?: false }
    }

    // ------------------------------------------------------------- listening

    private fun onOrbTap() {
        binding.orb.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
        hideKeyboard()
        when (state) {
            UiState.PAUSED -> resumeListening()
            UiState.LISTENING -> stopListening()
            UiState.ARMED, UiState.CONNECTING -> cancelVoiceTurn()
            UiState.SENDING, UiState.THINKING, UiState.SPEAKING -> {
                stopEverything()
                startListening()
            }
            else -> startListening()
        }
    }

    /** Cancels a turn that has not reached the socket yet, including the waiting-for-speech state. */
    private fun cancelVoiceTurn() {
        paused = false
        listening = false
        speechStarted = false
        voiceTurn++
        mainHandler.removeCallbacks(noSpeechTimeout)
        mainHandler.removeCallbacks(keyRetry)
        voice?.stop()
        binding.orb.setLevel(0f)
        stt?.cancel()
        updatePartial("")
        setState(UiState.IDLE)
        EventLog.add("Voice turn discarded")
    }

    /** Stops the microphone but keeps the Soniox socket and its transcript alive. */
    private fun pauseListening() {
        if (!listening || paused) return
        paused = true
        mainHandler.removeCallbacks(noSpeechTimeout)
        mainHandler.removeCallbacks(keyRetry)
        voice?.stop()
        binding.orb.setLevel(0f)
        setState(UiState.PAUSED)
        EventLog.add("Listening paused")
    }

    private fun resumeListening() {
        if (!listening || !paused) return
        paused = false
        if (speechStarted && stt?.isRunning() == true) {
            // The socket exists: restart capture and keep feeding the same session.
            if (voice?.start(gateOnSpeech = false) != true) {
                showError("Microphone unavailable")
                return
            }
            if (stt?.isOpen() == true) {
                setState(UiState.LISTENING)
                attachVoice()
            } else {
                setState(UiState.CONNECTING)
            }
            EventLog.add("Listening resumed, session kept")
            return
        }
        // No session yet (paused during the VAD wait): start the turn over locally.
        speechStarted = false
        val gate = VoiceSettings.vadGate(this)
        if (voice?.start(gateOnSpeech = gate) != true) {
            showError("Microphone unavailable")
            return
        }
        setState(UiState.ARMED)
        if (gate) {
            mainHandler.postDelayed(noSpeechTimeout, NO_SPEECH_TIMEOUT_MS)
        } else {
            onSpeechDetected()
        }
        EventLog.add("Listening resumed")
    }

    private fun togglePause() {
        when (state) {
            UiState.PAUSED -> resumeListening()
            UiState.LISTENING, UiState.ARMED, UiState.CONNECTING -> pauseListening()
            else -> Unit
        }
    }

    /** Stops the turn and drops the live transcript into the composer for editing. */
    private fun editTranscriptAsText() {
        val liveTurn = state == UiState.ARMED ||
            state == UiState.CONNECTING ||
            state == UiState.LISTENING ||
            state == UiState.PAUSED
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

    /**
     * Consumes a one-shot staged draft from the camera, a screenshot, or a share. The text joins
     * the composer; only the first image becomes the pending attachment because one chat turn
     * carries one attachment. The user still has to tap Send.
     */
    private fun consumeStagedContent(source: Intent?) {
        if (source == null) return
        val staged = CaptureStaging.consume(source)
        if (staged.isEmpty) return

        cancelDictation()
        applyMode(text = true, animate = false, focusInput = false)
        if (staged.text.isNotEmpty()) {
            val merged = CaptureStaging.combineText(binding.input.text.toString(), staged.text)
            binding.input.setText(merged)
            binding.input.setSelection(merged.length)
        }
        updateSendState()
        hideKeyboard()

        val first = staged.imagePaths.firstOrNull()
        if (first != null) {
            loadStagedAttachment(File(first), extraImages = staged.imagePaths.size - 1)
        }
        EventLog.add(
            "Staged ${if (first == null) "text" else "image"} in the composer",
        )
    }

    /** Reads a file Jude created itself through the same path as a picked document. */
    private fun loadStagedAttachment(file: File, extraImages: Int) {
        Thread {
            val result = runCatching {
                if (!file.isFile) throw IllegalArgumentException("The captured file is no longer available")
                readAttachment(Uri.fromFile(file))
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                result.onSuccess { attachment ->
                    pendingAttachment = attachment
                    updateAttachmentUi()
                    updateSendState()
                    if (extraImages > 0) {
                        Toast.makeText(
                            this,
                            "Jude sends one attachment per message; the first image is attached.",
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                }.onFailure { e ->
                    showError(e.message ?: "Could not read the captured file")
                }
            }
        }.start()
    }

    private fun chooseAttachment() {
        try {
            pickAttachment.launch(arrayOf("image/*", "application/pdf", "text/*", "application/json"))
        } catch (e: Exception) {
            showError("No file picker available")
        }
    }

    /**
     * Reads the chosen document on a worker thread. The bytes are Base64 encoded once and kept in
     * memory only. Captures add a transient cache copy, but this path never re-reads it.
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
        var name = uri.lastPathSegment?.substringAfterLast('/').orEmpty().ifBlank { "attachment" }
        runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (index >= 0) {
                            cursor.getString(index)?.takeIf { it.isNotBlank() }?.let { name = it }
                        }
                    }
                }
        }
        // A file:// URI (camera output, screenshot, shared copy) has no content resolver MIME
        // type, so the extension is the only hint the backend needs to build a data: URL.
        val mime = runCatching { contentResolver.getType(uri) }.getOrNull()
            ?: mimeFromName(name)
            ?: "application/octet-stream"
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
                if (AttachmentLimits.tooLarge(total.toLong())) {
                    throw IllegalArgumentException(AttachmentLimits.tooLargeMessage())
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

    private fun mimeFromName(name: String): String? {
        val suffix = name.substringAfterLast('.', "").lowercase(Locale.US)
        if (suffix.isEmpty()) return null
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(suffix)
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
        wantsDictation = false
        paused = false
        hideKeyboard()
        // A voice turn always wins: drop dictation and keep whatever the composer already holds.
        cancelDictation()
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
        updatePartial("")
        voiceTurn++
        listening = true
        speechStarted = false
        mainHandler.removeCallbacks(noSpeechTimeout)
        mainHandler.removeCallbacks(keyRetry)
        // The mic is hot, but nothing is on the wire until the VAD opens the gate.
        setState(UiState.ARMED)

        // Capture starts now, before any key fetch or socket: the pre-roll covers both.
        val gate = VoiceSettings.vadGate(this)
        if (voice?.start(gateOnSpeech = gate) != true) {
            listening = false
            speechStarted = false
            showError("Microphone unavailable")
            return
        }
        if (gate) {
            mainHandler.postDelayed(noSpeechTimeout, NO_SPEECH_TIMEOUT_MS)
        } else {
            // Nothing to wait for: connect immediately and flush the pre-roll on open.
            onSpeechDetected()
        }
    }

    /**
     * The VAD gate opened (or the gate is off). Fetch the short-lived key and open Soniox, once per
     * turn. Speech already captured keeps buffering until the socket is ready.
     */
    private fun onSpeechDetected() {
        if (!listening || speechStarted) return
        speechStarted = true
        mainHandler.removeCallbacks(noSpeechTimeout)
        EventLog.add("Speech detected, connecting Soniox")
        fetchSttKey(attempt = 0, turn = voiceTurn)
    }

    /**
     * Fetches the short-lived key and opens Soniox, once per turn. Speech already captured keeps
     * buffering in the pre-roll. A transport failure gets one quick retry before the turn is lost.
     */
    private fun fetchSttKey(attempt: Int, turn: Int) {
        // A paused turn must not be dragged back to Connecting by a late key fetch.
        if (!paused) setState(UiState.CONNECTING)

        tokens.fetch("stt") { result ->
            runOnUiThread {
                if (turn != voiceTurn || !listening || !speechStarted) return@runOnUiThread
                result.onSuccess { key ->
                    if (!paused) setState(UiState.CONNECTING)
                    stt?.start(key, VoiceSettings.autoSend(this@ConversationActivity))
                }.onFailure { e ->
                    if (attempt == 0) {
                        EventLog.add("Speech key fetch failed, retrying once: ${e.message}")
                        mainHandler.postDelayed(keyRetry, KEY_RETRY_DELAY_MS)
                        return@runOnUiThread
                    }
                    listening = false
                    speechStarted = false
                    mainHandler.removeCallbacks(keyRetry)
                    voice?.stop()
                    binding.orb.setLevel(0f)
                    showError(voiceKeyError(e))
                }
            }
        }
    }

    private fun stopListening() {
        if (!listening) return
        paused = false
        listening = false
        val hadSpeech = speechStarted
        speechStarted = false
        voiceTurn++
        mainHandler.removeCallbacks(noSpeechTimeout)
        mainHandler.removeCallbacks(keyRetry)
        voice?.stop()
        binding.orb.setLevel(0f)

        // Silence, or a tap before the socket opened: there is nothing to transcribe.
        if (!hadSpeech || stt?.isRunning() != true) {
            stt?.cancel()
            updatePartial("")
            setState(UiState.IDLE)
            return
        }
        setState(UiState.THINKING)
        setBusyStatus("Transcribing")
        stt?.finishInput()
    }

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
        if (listening || awaitingReply || speechActive || speechQueue.isNotEmpty()) {
            stopEverything(setIdle = false)
        }
        binding.input.setText("")
        addMessage(fromUser = true, text = text, attachment = attachment?.toMeta())
        ConversationStore.appendUser(this, activeConversationId, text, attachment?.toMeta())
        clearAttachment()
        respond(text, typedLanguage(), attachment)
    }

    /**
     * Long-press path for an assistant bubble: resend the user turn that produced it and stream the
     * replacement into the same bubble. The store rewrites that turn, so no duplicate reply lands
     * in the transcript and no duplicate user bubble is added.
     */
    private fun regenerateReply(assistantId: Long) {
        if (awaitingReply || listening || dictating) {
            Toast.makeText(this, "Wait for the current turn to finish", Toast.LENGTH_SHORT).show()
            return
        }
        val target = RegenerateTargets.find(messages, assistantId)
        if (target == null) {
            Toast.makeText(this, "No earlier user message to resend", Toast.LENGTH_SHORT).show()
            return
        }
        val storedAttachment = target.attachment
        val attachment = when {
            storedAttachment == null -> null
            storedAttachment.id.isNullOrBlank() -> {
                Toast.makeText(
                    this,
                    "Attachment can't be re-sent; regenerating the text only",
                    Toast.LENGTH_SHORT,
                ).show()
                null
            }
            else -> ChatAttachment(
                name = storedAttachment.name,
                mime = storedAttachment.mime ?: "application/octet-stream",
                size = storedAttachment.size,
                base64 = "",
                id = storedAttachment.id,
            )
        }
        if (speechActive || speechQueue.isNotEmpty()) cancelSpeech()
        respondNow(
            userText = target.userText,
            language = typedLanguage(),
            attachment = attachment,
            reuseMessageId = target.assistantId,
            replaceOrdinalFromEnd = target.assistantOrdinalFromEnd,
        )
    }

    /** Shares the stored transcript as plain text through the system chooser. */
    private fun shareTranscript() {
        val conversation = ConversationStore.snapshot(this, activeConversationId)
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

    private fun hideKeyboard() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(binding.input.windowToken, 0)
        binding.input.clearFocus()
    }

    private fun onDictateTap() {
        binding.dictate.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
        if (dictating) {
            stopDictation()
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            wantsDictation = true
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
        stt?.cancel()
        updatePartial("")

        dictating = true
        dictationFinalizing = false
        dictationEngineStarted = false
        dictationBase = binding.input.text.toString()
        val generation = ++dictationGeneration
        setDictationUi(true)

        // Capture starts before the key fetch; the pre-roll is flushed when the socket opens.
        if (voice?.start(gateOnSpeech = false) != true) {
            finishDictation(null)
            showError("Microphone unavailable")
            return
        }

        tokens.fetch("stt") { result ->
            runOnUiThread {
                if (!dictating || generation != dictationGeneration) return@runOnUiThread
                result.onSuccess { key ->
                    if (!dictating || generation != dictationGeneration) return@runOnUiThread
                    dictationEngineStarted = true
                    // Never auto-send dictation, even when "Send after a pause" is on.
                    stt?.start(key, autoEndpoint = false)
                }.onFailure { e ->
                    finishDictation(null)
                    showError(voiceKeyError(e))
                }
            }
        }
    }

    private fun stopDictation() {
        if (!dictating || dictationFinalizing) return
        voice?.stop()
        binding.orb.setLevel(0f)
        if (!dictationEngineStarted) {
            // The key fetch has not finished, so there is no stream to finalize.
            finishDictation(null)
            return
        }
        dictationFinalizing = true
        binding.input.contentDescription = "Finishing dictation"
        mainHandler.postDelayed(dictationFallback, 1800)
        stt?.finishInput()
    }

    /** Writes a final segment (or just clears the mode) without sending anything. */
    private fun finishDictation(finalText: String?) {
        if (!dictating) return
        mainHandler.removeCallbacks(noSpeechTimeout)
        voice?.stop()
        binding.orb.setLevel(0f)
        dictating = false
        dictationFinalizing = false
        dictationEngineStarted = false
        dictationGeneration++
        mainHandler.removeCallbacks(dictationFallback)
        stt?.cancel()
        if (finalText != null) {
            val merged = mergeDictation(finalText.trim())
            binding.input.setText(merged)
            binding.input.setSelection(merged.length)
        }
        setDictationUi(false)
    }

    /** Hard stop for voice turns and lifecycle events; the composer keeps whatever text it has. */
    private fun cancelDictation() {
        if (!dictating) return
        mainHandler.removeCallbacks(noSpeechTimeout)
        voice?.stop()
        binding.orb.setLevel(0f)
        dictating = false
        dictationFinalizing = false
        dictationEngineStarted = false
        dictationGeneration++
        mainHandler.removeCallbacks(dictationFallback)
        stt?.cancel()
        setDictationUi(false)
    }

    private fun applyDictationPartial(text: String) {
        val merged = mergeDictation(text.trim())
        if (binding.input.text.toString() == merged) return
        binding.input.setText(merged)
        binding.input.setSelection(merged.length)
    }

    /** Dictation appends after text that was already typed when the mic was tapped. */
    private fun mergeDictation(text: String): String {
        if (text.isBlank()) return dictationBase
        if (dictationBase.isBlank()) return text
        return if (dictationBase.last().isWhitespace()) dictationBase + text else "$dictationBase $text"
    }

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
        pendingTurnUsage = null
        streamingMessageId = null
        awaitingReply = true
        replyComplete = false
        setState(UiState.SENDING)
        backend.uploadAttachment(attachment) { result ->
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (generation != turnGeneration || !awaitingReply) return@runOnUiThread
                result.onSuccess { id ->
                    val stored = attachment.copy(id = id)
                    ConversationStore.setAttachmentId(this, replyConversationId, id)
                    updateUploadedAttachment(stored, replyConversationId)
                    respondNow(userText, language, stored)
                }.onFailure { e ->
                    awaitingReply = false
                    replyComplete = true
                    EventLog.add("Attachment upload failed: ${e.message}")
                    showError("Could not upload attachment: ${e.message}")
                    setState(UiState.IDLE)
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
        reuseMessageId: Long? = null,
        replaceOrdinalFromEnd: Int? = null,
    ) {
        val generation = ++turnGeneration
        replyConversationId = activeConversationId
        replyLanguage = language
        replyText.setLength(0)
        replyBuffer.setLength(0)
        pendingTurnUsage = null
        streamingMessageId = reuseMessageId
        replaceAssistantOrdinal = replaceOrdinalFromEnd
        awaitingReply = true
        replyComplete = false
        setState(UiState.SENDING)

        backend.chat(conversationId(), userText, attachment, language, object : JudeBackend.Listener {
            override fun onStart() = runOnUiThread {
                if (generation != turnGeneration || !awaitingReply) return@runOnUiThread
                setState(UiState.THINKING)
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

            override fun onUsage(usage: TurnUsage) = runOnUiThread {
                if (generation != turnGeneration) return@runOnUiThread
                pendingTurnUsage = usage
                ConversationStore.addUsage(this@ConversationActivity, replyConversationId, usage)
                streamingMessageId?.let { updateMessage(it, replyText.toString(), usage) }
            }

            override fun onNotice(text: String) = runOnUiThread {
                if (generation != turnGeneration || !awaitingReply) return@runOnUiThread
                addMessage(fromUser = false, text = "", chip = ActionChip(text = text, ok = true))
                // Persist like an action badge, so the reset survives a restart and is never spoken.
                val target = if (awaitingReply) replyConversationId else activeConversationId
                ConversationStore.appendChip(this@ConversationActivity, target, text, true, null)
            }

            override fun onDone(text: String) = runOnUiThread {
                if (generation != turnGeneration) return@runOnUiThread
                finishReply(text)
            }

            override fun onCancelled(text: String) = runOnUiThread {
                if (generation != turnGeneration) return@runOnUiThread
                cancelSpeech()
                finishReply(text)
                if (state != UiState.LISTENING) setState(UiState.IDLE)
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
        val usage = pendingTurnUsage
        if (streamingMessageId == null && replyText.isNotBlank()) {
            addMessage(fromUser = false, text = replyText.toString(), usage = usage)
        } else if (streamingMessageId != null) {
            updateMessage(streamingMessageId!!, replyText.toString(), usage)
        }
        // One write per turn: streaming deltas only touch the UI. Regenerate rewrites the turn
        // that was long-pressed instead of appending a second assistant reply.
        val replaceOrdinal = replaceAssistantOrdinal
        if (replaceOrdinal != null) {
            ConversationStore.replaceAssistant(
                this,
                replyConversationId,
                replaceOrdinal,
                replyText.toString(),
                usage,
            )
        } else {
            ConversationStore.upsertAssistant(
                this,
                replyConversationId,
                replyText.toString(),
                usage,
            )
        }
        pendingTurnUsage = null
        replaceAssistantOrdinal = null
        if (!speechActive && speechQueue.isEmpty() && state != UiState.LISTENING) {
            setState(UiState.IDLE)
        }
    }

    private fun newConversation() {
        turnGeneration++
        cancelDictation()
        stopEverything()
        clearAttachment()
        replaceAssistantOrdinal = null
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
            setState(UiState.IDLE)
            return
        }
        // A fresh id gets its own backend session on its first prompt; the old one is kept intact.
        val conversation = ConversationStore.create(this)
        activeConversationId = conversation.id
        replyConversationId = conversation.id
        replyText.setLength(0)
        loadTranscript(conversation)
        applyGreeting()
        binding.emptyState.animate().alpha(1f).setDuration(180).start()
        setState(UiState.IDLE)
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
        replaceAssistantOrdinal = null
        loadTranscript(conversation)
        setState(UiState.IDLE)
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
                    usage = stored.usage,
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
        if (speechActive || keyFetching || listening) return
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
        setState(UiState.SPEAKING)
        prefetchNextKey()
        tts?.speak(
            item.text,
            item.language,
            VoiceSettings.voiceFor(this, item.language),
            VoiceSettings.speed(this),
            key,
            object : SonioxTtsEngine.Listener {
                override fun onSpeakingStarted() = runOnUiThread {
                    if (!listening) setState(UiState.SPEAKING)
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
            },
        )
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
        if (replyComplete && !listening && state == UiState.SPEAKING) setState(UiState.IDLE)
    }

    private fun cancelSpeech() {
        speechQueue.clear()
        prefetchedKey = null
        tts?.stop()
        speechActive = false
    }

    private fun stopEverything(setIdle: Boolean = true) {
        paused = false
        listening = false
        speechStarted = false
        mainHandler.removeCallbacks(noSpeechTimeout)
        voice?.stop()
        binding.orb.setLevel(0f)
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
        if (setIdle) setState(UiState.IDLE)
    }

    // ------------------------------------------------------------- transcript

    private fun addMessage(
        fromUser: Boolean,
        text: String,
        chip: ActionChip? = null,
        attachment: AttachmentMeta? = null,
        usage: TurnUsage? = null,
    ): Long {
        val message = Message(nextMessageId++, fromUser, text, chip, attachment, usage)
        messages.add(message)
        submitMessages()
        return message.id
    }

    /** Shown inline as soon as the phone executes an action, before the reply is spoken. */
    private fun onActionEvent(event: ActionEvent) {
        val chip = ActionCopy.chip(event) ?: return
        addMessage(fromUser = false, text = "", chip = chip)
        // Persist the badge with the transcript so it survives a restart, like text turns do.
        val target = if (awaitingReply) replyConversationId else activeConversationId
        ConversationStore.appendChip(this, target, chip.text, chip.ok, chip.detail)
    }

    private fun updateMessage(id: Long, text: String, usage: TurnUsage? = null) {
        val index = messages.indexOfFirst { it.id == id }
        if (index < 0) return
        messages[index] = messages[index].copy(text = text, usage = usage)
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

    /**
     * A rejected key request means the backend is up and unhappy; a transport failure usually means
     * the laptop or Tailscale is down. Neither should surface as a raw OkHttp message.
     */
    private fun voiceKeyError(e: Throwable): String =
        if (e is KeyRequestException) {
            "Voice key failed: ${e.message}"
        } else {
            "Laptop offline — check the backend and Tailscale"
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
                    state == UiState.IDLE && changed -> setState(UiState.IDLE)
                    reachable && offlineBlocked && state == UiState.ERROR -> setState(UiState.IDLE)
                }
            }
        }
    }

    private fun setState(newState: UiState) {
        state = newState
        mainHandler.removeCallbacks(thinkingDots)
        binding.hint.setTextColor(judePalette.textMuted)
        when (newState) {
            UiState.IDLE -> {
                binding.orb.mode = MicOrbView.Mode.IDLE
                binding.hint.text = idleHint()
                offlineBlocked = false
                setPill(null)
                updatePartial("")
            }
            UiState.ARMED -> {
                // Capture is already live: rings react to the mic before any key fetch or socket.
                binding.orb.mode = MicOrbView.Mode.LISTENING
                binding.hint.text = "Speak · tap to cancel"
                setPill(null)
            }
            UiState.CONNECTING -> {
                binding.orb.mode = MicOrbView.Mode.CONNECTING
                binding.hint.text = "Tap to cancel"
                setPill("Connecting")
            }
            UiState.LISTENING -> {
                binding.orb.mode = MicOrbView.Mode.LISTENING
                binding.hint.text = if (VoiceSettings.autoSend(this)) {
                    "Pause to send · tap to finish"
                } else {
                    "Tap to send"
                }
                setPill(null)
            }
            UiState.PAUSED -> {
                binding.orb.mode = MicOrbView.Mode.PAUSED
                binding.hint.text = "Paused · tap orb to resume"
                setPill(null)
            }
            UiState.SENDING -> {
                binding.orb.mode = MicOrbView.Mode.THINKING
                binding.hint.text = "Tap to interrupt"
                setBusyStatus("Sending")
            }
            UiState.THINKING -> {
                binding.orb.mode = MicOrbView.Mode.THINKING
                binding.hint.text = "Tap to interrupt"
                setBusyStatus("Thinking")
            }
            UiState.SPEAKING -> {
                binding.orb.mode = MicOrbView.Mode.SPEAKING
                binding.hint.text = "Tap to interrupt"
                setPill("Speaking")
            }
            UiState.ERROR -> {
                binding.orb.mode = MicOrbView.Mode.IDLE
                setPill(null)
            }
        }
        binding.orb.contentDescription = when (newState) {
            UiState.LISTENING -> "Stop listening"
            UiState.PAUSED -> "Resume listening"
            UiState.ARMED, UiState.CONNECTING -> "Cancel voice turn"
            UiState.SENDING, UiState.THINKING -> "Interrupt the assistant"
            UiState.SPEAKING -> "Talk to the assistant"
            else -> "Talk"
        }
        updateOrbControls()
    }

    /**
     * One action per orb slot: cancel/pause during a voice turn, stop during playback, and the
     * attachment button only when the left slot is free.
     */
    private fun updateOrbControls() {
        val voiceTurn = state == UiState.ARMED ||
            state == UiState.CONNECTING ||
            state == UiState.LISTENING ||
            state == UiState.PAUSED
        binding.cancelTurn.visibility = if (voiceTurn) View.VISIBLE else View.GONE
        binding.pauseTurn.visibility = if (voiceTurn) View.VISIBLE else View.GONE
        binding.pauseTurn.setImageResource(
            if (state == UiState.PAUSED) R.drawable.ic_play else R.drawable.ic_pause,
        )
        binding.pauseTurn.contentDescription =
            if (state == UiState.PAUSED) "Resume listening" else "Pause listening"
        binding.stopVoice.visibility = if (state == UiState.SPEAKING) View.VISIBLE else View.GONE
        binding.attachOrb.visibility = if (voiceTurn || state == UiState.SPEAKING || textMode) {
            View.GONE
        } else {
            View.VISIBLE
        }
        binding.useText.visibility = if (voiceTurn) View.VISIBLE else View.GONE
        binding.orb.alpha = if (state == UiState.PAUSED) 0.55f else 1f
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
        if (state != UiState.THINKING) return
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
        paused = false
        listening = false
        speechStarted = false
        voiceTurn++
        offlineBlocked = false
        mainHandler.removeCallbacks(noSpeechTimeout)
        mainHandler.removeCallbacks(keyRetry)
        voice?.stop()
        stt?.cancel()
        binding.orb.setLevel(0f)
        awaitingReply = false
        replyComplete = true
        cancelSpeech()
        replaceAssistantOrdinal = null
        state = UiState.ERROR
        mainHandler.removeCallbacks(thinkingDots)
        binding.orb.mode = MicOrbView.Mode.IDLE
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
            if (listening) stopListening()
        }, 7000)
    }

    /** Plays a phrase without touching conversation state, so STT can listen to it. */
    private fun playPhraseOnly(text: String, language: String) {
        tokens.fetch("tts") { result ->
            runOnUiThread {
                result.onSuccess { key ->
                    tts?.speak(
                        text,
                        language,
                        VoiceSettings.voiceFor(this, language),
                        VoiceSettings.speed(this),
                        key,
                        object : SonioxTtsEngine.Listener {
                            override fun onSpeakingStarted() = Unit
                            override fun onFinished() = Unit
                            override fun onError(message: String) {
                                EventLog.add("Loopback TTS error: $message")
                            }
                        },
                    )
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
        ConfirmationGate.attach(this)
        ActionEvents.listener = { event -> onActionEvent(event) }
        // Returning from settings with readback now off: stop the current sentence, settle.
        if (!spokenRepliesEnabled() && (speechActive || state == UiState.SPEAKING)) {
            cancelSpeech()
            if (!listening) setState(UiState.IDLE)
        }
        if (CapabilityState.notificationAccess(this) && !JudeNotificationListener.connected()) {
            JudeNotificationListener.rebind(this)
        }
        // A selection made on the conversation list applies as soon as we are back.
        val storeActive = ConversationStore.activeId(this)
        if (storeActive != activeConversationId) selectConversation(storeActive)
        refreshConnection()
        // Reachability drives the idle hint: probe now and keep it fresh while visible.
        mainHandler.removeCallbacks(backendProbe)
        mainHandler.post(backendProbe)
    }

    /** Pairing or rotation happened in Settings: drop the old token without an app restart. */
    private fun refreshConnection() {
        val previous = connectionGeneration
        val paired = BackendPairing.isPaired(this)
        ensureEngines()
        if (connectionGeneration == previous) return
        if (ActionSettings.actionsEnabled(this)) {
            DeviceBridgeService.stop(this)
            if (paired) DeviceBridgeService.start(this)
        }
        if (!paired) {
            showError("Not paired. Open Settings → Connection and pair with your laptop.")
        }
    }

    override fun onPause() {
        AppVisibility.visible = false
        ConfirmationGate.detach(this)
        confirmationSheet?.dismiss()
        confirmationSheet = null
        ActionEvents.listener = null
        mainHandler.removeCallbacks(noSpeechTimeout)
        mainHandler.removeCallbacks(backendProbe)
        if (listening) {
            val hadSpeech = speechStarted
            paused = false
            listening = false
            speechStarted = false
            voice?.stop()
            binding.orb.setLevel(0f)
            if (hadSpeech && stt?.isRunning() == true) {
                stt?.finishInput()
            } else {
                stt?.cancel()
                updatePartial("")
                setState(UiState.IDLE)
            }
        }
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
        cancelDictation()
        mainHandler.removeCallbacksAndMessages(null)
        voice?.stop()
        stt?.cancel()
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
        val forDictation = wantsDictation
        wantsDictation = false
        if (granted) {
            if (forDictation) startDictation() else startListening()
        } else {
            showError("Microphone permission is required.")
        }
    }

    private fun conversationId(): String = activeConversationId

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_DEV_TESTS = "dev_tests"
        const val EXTRA_VOICE_ENTRY = "voice_entry"

        /** Opens one existing conversation, used by a briefing notification's Talk action. */
        const val EXTRA_CONVERSATION_ID = "conversation_id"
        private const val KEY_DEV_TESTS_SHOWN = "dev_tests_shown"
        private const val REQUEST_MIC = 11
        private const val NO_SPEECH_TIMEOUT_MS = 15_000L
        /** One retry of the speech-key fetch, covered by the pre-roll ring. */
        private const val KEY_RETRY_DELAY_MS = 700L
        /** How often the visible screen re-probes `/health` for the offline hint. */
        private const val PROBE_INTERVAL_MS = 15_000L
        private const val MODE_FADE_MS = 160L
        private const val VERTICAL_SWIPE_DP = 56
        private const val VERTICAL_SWIPE_MS = 800L
        private const val HORIZONTAL_SWIPE_MS = 700L
        private const val HORIZONTAL_SWIPE_FRACTION = 0.22f

        /**
         * Intent used by the camera, screenshot, and share entry points. It carries a draft only:
         * no message is sent and the existing send button stays in charge.
         */
        fun stagedIntent(context: Context, text: String?, imagePaths: List<String>): Intent =
            Intent(context, ConversationActivity::class.java)
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP,
                )
                .also { CaptureStaging.applyTo(it, CaptureStaging.read(text, imagePaths)) }
    }
}

