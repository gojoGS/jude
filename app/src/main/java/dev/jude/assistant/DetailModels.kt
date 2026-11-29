package dev.jude.assistant

import android.content.Context
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView


/** One labelled fact rendered as a form row, shared by approval sheets and action badges. */
data class DetailFact(val label: String, val value: String)

/**
 * Structured detail behind an action badge. Same grammar as a confirmation request: an optional
 * category, a summary line, labelled facts, and a caution note.
 */
data class ActionDetail(
    val kind: String = "",
    val summary: String = "",
    val fields: List<DetailFact> = emptyList(),
    val note: String = "",
) {
    fun isEmpty(): Boolean =
        kind.isBlank() && summary.isBlank() && fields.isEmpty() && note.isBlank()
}

/** Renders the shared label/value card and its dividers. */
object DetailViews {

    fun renderFields(container: LinearLayout, fields: List<DetailFact>) {
        container.removeAllViews()
        if (fields.isEmpty()) {
            container.visibility = View.GONE
            return
        }
        container.visibility = View.VISIBLE
        val palette = JudePalette(container.context)
        val type = JudeType(container.context)
        fields.forEachIndexed { index, field ->
            if (index > 0) container.addView(divider(container.context, palette.stroke))
            val row = View.inflate(container.context, R.layout.item_confirmation_field, null)
            row.findViewById<TextView>(R.id.fieldLabel).apply {
                text = field.label
                typeface = type.ui
                setTextColor(palette.link)
            }
            row.findViewById<TextView>(R.id.fieldValue).apply {
                text = field.value
                typeface = type.body
                setTextColor(palette.textPrimary)
            }
            container.addView(row)
        }
    }

    private fun divider(context: Context, color: Int): View = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                1f,
                context.resources.displayMetrics,
            ).toInt().coerceAtLeast(1),
        )
        setBackgroundColor(color)
    }
}
