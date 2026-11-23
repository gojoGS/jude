package dev.jude.assistant

import android.content.Context
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale

/** One labelled fact in a confirmation request, shown as a form row instead of prose. */
data class ConfirmationField(val label: String, val value: String)

/**
 * What the Allow / Cancel sheet shows. The request is kept as parts — a category, title,
 * one-line summary, labelled fields, and a caution note — so the user can scan who, what, and
 * when instead of parsing a paragraph.
 */
data class ConfirmationRequest(
    val title: String,
    val summary: String = "",
    val kind: String = "",
    val fields: List<ConfirmationField> = emptyList(),
    val note: String = "",
    val allowLabel: String = "Allow",
)

/** Binds a [ConfirmationRequest] to the widget ids in `sheet_confirmation.xml`. */
object ConfirmationSheet {

    fun populate(root: View, request: ConfirmationRequest) {
        val kind = root.findViewById<TextView>(R.id.confirmKind)
        if (request.kind.isBlank()) {
            kind.visibility = View.GONE
        } else {
            kind.visibility = View.VISIBLE
            kind.text = request.kind.uppercase(Locale.getDefault())
        }

        root.findViewById<TextView>(R.id.confirmTitle).text = request.title

        val summary = root.findViewById<TextView>(R.id.confirmMessage)
        if (request.summary.isBlank()) {
            summary.visibility = View.GONE
        } else {
            summary.visibility = View.VISIBLE
            summary.text = request.summary
        }

        val fields = root.findViewById<LinearLayout>(R.id.confirmFields)
        fields.removeAllViews()
        if (request.fields.isEmpty()) {
            fields.visibility = View.GONE
        } else {
            fields.visibility = View.VISIBLE
            request.fields.forEachIndexed { index, field ->
                if (index > 0) fields.addView(divider(root.context))
                val row = View.inflate(root.context, R.layout.item_confirmation_field, null)
                row.findViewById<TextView>(R.id.fieldLabel).text = field.label
                row.findViewById<TextView>(R.id.fieldValue).text = field.value
                fields.addView(row)
            }
        }

        val note = root.findViewById<View>(R.id.confirmNote)
        if (request.note.isBlank()) {
            note.visibility = View.GONE
        } else {
            note.visibility = View.VISIBLE
            root.findViewById<TextView>(R.id.confirmNoteText).text = request.note
        }

        root.findViewById<TextView>(R.id.confirmAllow).text = request.allowLabel
    }

    private fun divider(context: Context): View = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP,
                1f,
                context.resources.displayMetrics,
            ).toInt().coerceAtLeast(1),
        )
        setBackgroundColor(context.getColor(R.color.stroke))
    }
}
