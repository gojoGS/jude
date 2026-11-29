package dev.jude.assistant

import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale

/**
 * What the Allow / Cancel sheet shows. The request is kept as parts — a category, title,
 * one-line summary, labelled fields, and a caution note — so the user can scan who, what, and
 * when instead of parsing a paragraph.
 */
data class ConfirmationRequest(
    val title: String,
    val summary: String = "",
    val kind: String = "",
    val fields: List<DetailFact> = emptyList(),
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

        DetailViews.renderFields(root.findViewById(R.id.confirmFields), request.fields)

        val note = root.findViewById<View>(R.id.confirmNote)
        if (request.note.isBlank()) {
            note.visibility = View.GONE
        } else {
            note.visibility = View.VISIBLE
            root.findViewById<TextView>(R.id.confirmNoteText).text = request.note
        }

        root.findViewById<TextView>(R.id.confirmAllow).text = request.allowLabel
    }
}
