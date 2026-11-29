package dev.jude.assistant

import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import dev.jude.assistant.databinding.ActivityConversationBinding
import kotlin.math.abs


/**
 * Bottom-bar gestures: an upward swipe toggles orb/composer, a sideways swipe starts a new
 * conversation or opens the list.
 *
 * The screen forwards every touch event here before passing it to the view hierarchy, so the
 * transcript keeps normal scrolling and taps. Decisions that own app state come back through
 * [Callbacks].
 */
internal class SwipeGestures(
    private val activity: android.content.Context,
    private val binding: ActivityConversationBinding,
    private val callbacks: Callbacks,
) {

    interface Callbacks {
        /** Switches orb/composer; false means the conversation is too busy. */
        fun toggleMode(): Boolean

        fun newConversation()

        fun openConversationList()
    }

    private var tracking = false
    private var downX = 0f
    private var downY = 0f
    private var downTime = 0L
    private var startedInInput = false

    fun track(ev: MotionEvent) {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                tracking = true
                downX = ev.x
                downY = ev.y
                downTime = ev.eventTime
                startedInInput = isInsideInput(ev.x, ev.y)
            }
            MotionEvent.ACTION_UP -> {
                if (tracking) {
                    tracking = false
                    onGestureUp(ev)
                }
            }
            MotionEvent.ACTION_CANCEL -> tracking = false
        }
    }

    private fun onGestureUp(ev: MotionEvent) {
        val width = binding.root.width
        if (width <= 0) return
        val dx = ev.x - downX
        val dy = ev.y - downY
        val duration = ev.eventTime - downTime

        // Upward swipe from the bottom bar: orb <-> composer.
        val upDistance = -dy
        if (duration < VERTICAL_SWIPE_MS &&
            upDistance >= activity.dp(VERTICAL_SWIPE_DP) &&
            upDistance > 1.2f * abs(dx) &&
            startedInBottomBar()
        ) {
            if (callbacks.toggleMode()) {
                binding.root.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            }
            return
        }

        // Horizontal swipe across the content: new conversation, or the list.
        if (duration >= HORIZONTAL_SWIPE_MS) return
        if (abs(dx) < width * HORIZONTAL_SWIPE_FRACTION) return
        if (abs(dx) <= 1.6f * abs(dy)) return
        if (startedInInput || hasTextSelection() || startedInComposer()) return
        binding.root.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        if (dx < 0) callbacks.newConversation() else callbacks.openConversationList()
    }

    /** Any upward swipe that starts on the bottom bar, including when the keyboard lifts it. */
    private fun startedInBottomBar(): Boolean = downY >= yInWindow(binding.bottomBar)

    private fun startedInComposer(): Boolean {
        if (binding.composer.visibility != View.VISIBLE) return false
        return downY >= yInWindow(binding.composer)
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

    companion object {
        private const val VERTICAL_SWIPE_DP = 56
        private const val VERTICAL_SWIPE_MS = 800L
        private const val HORIZONTAL_SWIPE_MS = 700L
        private const val HORIZONTAL_SWIPE_FRACTION = 0.22f
    }
}
