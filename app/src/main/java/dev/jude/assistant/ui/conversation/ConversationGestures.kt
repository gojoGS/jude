package dev.jude.assistant.ui.conversation

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/**
 * The screen's two swipe gestures, kept out of the layout file.
 *
 * Both observe the pointer stream on the final pass and never consume it, so taps, scrolling, and
 * text selection inside the content keep working. A gesture only counts when it is quick and
 * dominated by one axis.
 */

/**
 * Upward swipe on the bottom bar swaps the orb and the composer, exactly like the old gesture.
 * Only the result is used, and the pointer stream is observed on the final pass so children keep
 * their taps and scrolling.
 */
internal fun Modifier.verticalSwipeUp(onSwipe: () -> Boolean): Modifier = composed {
    val haptics = LocalHapticFeedback.current
    val threshold = with(LocalDensity.current) { VERTICAL_SWIPE_DP.dp.toPx() }
    pointerInput(threshold) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val trace = trackDrag(down)
            if (isUpSwipe(trace, threshold)) {
                if (onSwipe()) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            }
        }
    }
}

/** Sideways swipes over the content start a new conversation or open the list. */
internal fun Modifier.horizontalSwipes(
    onSwipeLeft: () -> Unit,
    onSwipeRight: () -> Unit,
): Modifier = composed {
    val haptics = LocalHapticFeedback.current
    pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val trace = trackDrag(down)
            val direction = horizontalDirection(trace, size.width.toFloat()) ?: return@awaitEachGesture
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            if (direction < 0) onSwipeLeft() else onSwipeRight()
        }
    }
}

/** The pointer path from press to release, observed without consuming the event stream. */
private data class DragTrace(
    val start: Offset,
    val end: Offset,
    val began: Long,
    val ended: Long,
)

private suspend fun AwaitPointerEventScope.trackDrag(down: PointerInputChange): DragTrace {
    var end = down.position
    var ended = down.uptimeMillis
    var finished = false
    while (!finished) {
        val event = awaitPointerEvent(PointerEventPass.Final)
        val change = event.changes.firstOrNull { it.id == down.id }
        if (change == null) {
            finished = true
        } else {
            end = change.position
            ended = change.uptimeMillis
            finished = !change.pressed
        }
    }
    return DragTrace(start = down.position, end = end, began = down.uptimeMillis, ended = ended)
}

private fun isUpSwipe(trace: DragTrace, threshold: Float): Boolean {
    val dx = trace.end.x - trace.start.x
    val up = trace.start.y - trace.end.y
    return trace.ended - trace.began < SWIPE_MS &&
        up >= threshold &&
        up > 1.2f * abs(dx)
}

private fun horizontalDirection(trace: DragTrace, width: Float): Int? {
    if (width <= 0f) return null
    val dx = trace.end.x - trace.start.x
    val dy = trace.end.y - trace.start.y
    if (trace.ended - trace.began >= SWIPE_MS) return null
    if (abs(dx) < width * HORIZONTAL_SWIPE_FRACTION) return null
    if (abs(dx) <= 1.6f * abs(dy)) return null
    return if (dx < 0f) -1 else 1
}

private const val SWIPE_MS = 800L

private const val VERTICAL_SWIPE_DP = 56

private const val HORIZONTAL_SWIPE_FRACTION = 0.22f
