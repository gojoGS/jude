package dev.jude.assistant.conversation

/**
 * Decides whether transcript changes should keep the newest item in view.
 *
 * The tolerance absorbs the partial row the list often rests on after an insert animation, so a
 * list that looks pinned still follows. Positions are the values visible before the list changes:
 * [androidx.recyclerview.widget.ListAdapter] applies its diff asynchronously, so after submitting
 * a new list the old layout no longer describes where the user was.
 */
internal object TranscriptScrollPolicy {
    /** Rows above the last one that still count as "at the bottom". */
    const val BOTTOM_TOLERANCE = 1

    fun shouldFollow(
        lastVisiblePosition: Int,
        itemCount: Int,
        tolerance: Int = BOTTOM_TOLERANCE,
    ): Boolean {
        // Empty or not laid out yet: the first content should land at the newest item.
        if (itemCount <= 0 || lastVisiblePosition < 0) return true
        return lastVisiblePosition >= itemCount - 1 - tolerance
    }
}
