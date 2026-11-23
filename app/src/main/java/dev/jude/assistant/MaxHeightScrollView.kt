package dev.jude.assistant

import android.content.Context
import android.util.AttributeSet
import androidx.core.widget.NestedScrollView

/**
 * A [NestedScrollView] that never measures taller than [maxHeight]. Sheets use it so long
 * content scrolls inside the sheet instead of pushing the action row off the screen.
 */
class MaxHeightScrollView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : NestedScrollView(context, attrs, defStyleAttr) {

    var maxHeight: Int = Int.MAX_VALUE

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val available = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) {
            maxHeight
        } else {
            MeasureSpec.getSize(heightMeasureSpec)
        }
        val capped = MeasureSpec.makeMeasureSpec(minOf(available, maxHeight), MeasureSpec.AT_MOST)
        super.onMeasure(widthMeasureSpec, capped)
    }
}
