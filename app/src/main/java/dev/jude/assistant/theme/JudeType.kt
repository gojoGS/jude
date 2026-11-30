package dev.jude.assistant.theme

import android.content.Context
import android.graphics.Typeface
import android.util.TypedValue
import androidx.core.content.res.ResourcesCompat
import dev.jude.assistant.R

/** Typefaces for the installed theme. Each weight is a real font resource, not synthetic bold. */
class JudeType(context: Context) {

    private val displayRes = fontRes(context, R.attr.judeDisplayFont)
    private val titleRes = fontRes(context, R.attr.judeTitleFont)
    private val bodyRes = fontRes(context, R.attr.judeBodyFont)
    private val bodyStrongRes = fontRes(context, R.attr.judeBodyStrongFont)
    private val uiRes = fontRes(context, R.attr.judeUiFont)

    val display: Typeface = load(context, displayRes, Typeface.SERIF)
    val title: Typeface = load(context, titleRes, Typeface.SERIF)
    val body: Typeface = load(context, bodyRes, Typeface.SANS_SERIF)
    val bodyStrong: Typeface = load(context, bodyStrongRes, body)
    val ui: Typeface = load(context, uiRes, bodyStrong)

    private fun load(context: Context, res: Int, fallback: Typeface): Typeface =
        if (res == 0) fallback else ResourcesCompat.getFont(context, res) ?: fallback

    private fun fontRes(context: Context, attr: Int): Int {
        val attrs = context.obtainStyledAttributes(intArrayOf(attr))
        val res = attrs.getResourceId(0, 0)
        attrs.recycle()
        return res
    }
}

/** Resolves a color attr from any themed context, used by previews and dialogs. */
fun android.content.Context.judeColor(attr: Int, fallback: Int): Int {
    val value = TypedValue()
    if (!theme.resolveAttribute(attr, value, true)) return fallback
    return if (value.resourceId != 0) getColor(value.resourceId) else value.data
}
