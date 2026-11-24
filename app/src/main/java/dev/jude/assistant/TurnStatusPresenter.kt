package dev.jude.assistant

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.InputMethodManager
import androidx.core.view.updatePadding
import dev.jude.assistant.databinding.ActivityConversationBinding
import java.util.Calendar

/**
 * Owns the conversation chrome and status: bottom mode, greeting, orb/hint/pill, busy dots,
 * partial transcript, composer enabled state, dictation labels, and the error copy.
 *
 * It renders only; turn cleanup stays on the screen, which calls [showError] after stopping
 * voice, reply, and speech. Decisions that need app state come back through [Callbacks].
 */
internal class TurnStatusPresenter(
    private val context: Context,
    private val binding: ActivityConversationBinding,
    private val skin: JudeSkin,
    private val palette: JudePalette,
    private val type: JudeType,
    private val callbacks: Callbacks,
) {

    interface Callbacks {
        /** True while a voice turn, reply, or spoken reply owns the conversation. */
        fun isTurnBusy(): Boolean

        fun pendingAttachment(): ChatAttachment?

        fun autoSend(): Boolean
    }

    private val handler = Handler(Looper.getMainLooper())

    var state = AssistantState.IDLE
        private set

    /** Cached `/health` result; null until the first probe returns. */
    var backendReachable: Boolean? = null

    /** True while the error on screen is the "laptop offline" block, so a probe can clear it. */
    var offlineBlocked = false
        private set

    fun markOfflineBlocked() {
        offlineBlocked = true
    }

    /** Label under the animated dots: Sending, Thinking, or a friendly tool status. */
    private var busyStatus = "Thinking"
    private var dots = 0

    /**
     * Bottom-bar mode: true shows the text composer, false shows the orb. Only idle conversations
     * switch, so the stop control never disappears mid-reply.
     */
    private var textMode = false

    private val thinkingDots = object : Runnable {
        override fun run() {
            if (state != AssistantState.SENDING && state != AssistantState.THINKING) return
            dots = (dots + 1) % 4
            binding.statusText.text = busyStatus + ".".repeat(dots)
            handler.postDelayed(this, 340)
        }
    }

    /** Typography, skin backgrounds, and the initial empty state. */
    fun styleScreen() {
        binding.emptyTitle.typeface = type.display
        binding.emptySubtitle.typeface = type.body
        binding.wordmark.typeface = type.display
        binding.emptySubtitle.setTextColor(palette.textSecondary)
        binding.partial.background = skin.partial()
        binding.pendingAttachment.background = skin.partial()
        binding.statusPill.background = skin.pill()
        binding.statusDot.background = skin.dot(palette.accentAlt)
        binding.statusText.setTextColor(skin.statusTextColor)
        binding.inputFrame.background = skin.input()
    }

    fun applyWindowInsets() {
        binding.root.setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
            )
            val ime = insets.getInsets(WindowInsets.Type.ime())
            binding.header.updatePadding(top = bars.top + context.dp(10))
            // Lift the composer above the keyboard, but never below the system bars.
            binding.bottomBar.updatePadding(bottom = maxOf(bars.bottom, ime.bottom) + context.dp(16))
            insets
        }
        binding.root.requestApplyInsets()
    }

    fun applyGreeting() {
        binding.emptyTitle.typeface = type.display
        binding.emptyTitle.textSize = skin.greetingSize
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val part = when (hour) {
            in 5..11 -> "Good morning"
            in 12..17 -> "Good afternoon"
            else -> "Good evening"
        }
        binding.emptyTitle.text = "$part."
        binding.emptySubtitle.text = "Tap the orb, or swipe up to type."
    }

    /** Orb mode shows the orb and hint; text mode shows the composer and the keyboard. */
    fun applyMode(text: Boolean, animate: Boolean) {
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
                (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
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

    fun toggleMode(): Boolean {
        // Only an idle or failed conversation may switch: SPEAKING owns the stop button and the
        // live audio states own the mic.
        if (state != AssistantState.IDLE && state != AssistantState.ERROR) return false
        if (callbacks.isTurnBusy()) return false
        applyMode(text = !textMode, animate = true)
        return true
    }

    fun hideKeyboard() {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(binding.input.windowToken, 0)
        binding.input.clearFocus()
    }

    fun updatePartial(text: String) {
        val trimmed = text.trim()
        binding.partial.text = trimmed
        binding.partial.visibility = if (trimmed.isEmpty()) View.GONE else View.VISIBLE
    }

    fun updateSendState() {
        val hasContent = binding.input.text.isNotBlank() || callbacks.pendingAttachment() != null
        binding.send.isEnabled = hasContent
        binding.send.alpha = if (hasContent) 1f else 0.4f
    }

    fun updateAttachmentUi() {
        val attachment = callbacks.pendingAttachment()
        binding.pendingAttachment.visibility =
            if (attachment == null) View.GONE else View.VISIBLE
        binding.pendingAttachmentName.text = attachment?.name.orEmpty()
    }

    fun setDictationUi(active: Boolean) {
        binding.dictate.setImageResource(if (active) R.drawable.ic_stop else R.drawable.ic_mic)
        binding.dictate.contentDescription = if (active) "Stop dictation" else "Dictate a message"
        binding.input.contentDescription = if (active) "Dictating. Tap stop to finish." else "Message Jude"
        binding.input.setHint(if (active) "Listening… tap stop to finish" else "Message Jude")
    }

    fun applyDictationPartial(merged: String) {
        if (binding.input.text.toString() == merged) return
        binding.input.setText(merged)
        binding.input.setSelection(merged.length)
    }

    /** Writes the final dictation segment into the composer without sending anything. */
    fun applyDictationResult(merged: String?) {
        if (merged != null) {
            binding.input.setText(merged)
            binding.input.setSelection(merged.length)
        }
        setDictationUi(false)
    }

    /** Stops the live turn and drops its partial transcript into the composer for editing. */
    fun editTranscriptAsText(onCancel: () -> Unit) {
        val liveTurn = state == AssistantState.ARMED ||
            state == AssistantState.CONNECTING ||
            state == AssistantState.LISTENING ||
            state == AssistantState.PAUSED
        if (!liveTurn) return
        val transcript = binding.partial.text.toString().trim()
        val existing = binding.input.text.toString()
        onCancel()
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

    fun setState(newState: AssistantState) {
        state = newState
        binding.orb.state = newState
        handler.removeCallbacks(thinkingDots)
        binding.hint.setTextColor(palette.textMuted)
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
                binding.hint.text = if (callbacks.autoSend()) {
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
    fun setBusyStatus(label: String) {
        busyStatus = label
        dots = 0
        binding.statusText.text = label
        setPill(label)
        handler.removeCallbacks(thinkingDots)
        handler.post(thinkingDots)
    }

    /**
     * A running tool replaces "Thinking" with a friendly label; finishing returns to "Thinking"
     * only while the turn is still reasoning, never over a terminal or speaking state.
     */
    fun showToolStatus(name: String, running: Boolean) {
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

    /** Error rendering; the screen has already stopped voice, reply, and speech. */
    fun showError(message: String) {
        offlineBlocked = false
        state = AssistantState.ERROR
        binding.orb.state = AssistantState.ERROR
        handler.removeCallbacks(thinkingDots)
        binding.hint.setTextColor(palette.danger)
        binding.hint.text = message
        setPill(null)
        updateOrbControls()
        EventLog.add(message)
    }

    fun dispose() {
        handler.removeCallbacksAndMessages(null)
    }

    /** Idle guidance matches what the app can actually do right now. */
    private fun idleHint(): String =
        if (backendReachable == false) {
            "Laptop offline · tap to type"
        } else {
            "Tap to speak · swipe up to type"
        }

    companion object {
        private const val MODE_FADE_MS = 160L
    }
}
