package dev.jude.assistant

import android.graphics.Color
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog

/**
 * Hosts the Allow/Cancel bottom sheet for one confirmation request.
 *
 * The sheet starts expanded, can be dragged down to a small header, and never dismisses by drag:
 * the decision stays pending until the user taps Allow or Cancel. A drag-away reports a denial.
 */
internal class ConfirmationPresenter(
    private val activity: AppCompatActivity,
    private val skin: JudeSkin,
) {

    private var sheet: BottomSheetDialog? = null

    fun show(request: ConfirmationRequest, onResult: (Boolean) -> Unit) {
        sheet?.dismiss()
        val dialog = BottomSheetDialog(activity)
        val view = activity.layoutInflater.inflate(R.layout.sheet_confirmation, null)
        dialog.setContentView(view)
        dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            ?.setBackgroundColor(Color.TRANSPARENT)
        dialog.setCancelable(false)

        ConfirmationSheet.populate(view, request)
        skin.applyConfirmation(view)

        // Long requests scroll inside the sheet so the Allow / Cancel row stays visible.
        view.findViewById<MaxHeightScrollView>(R.id.confirmScroll).maxHeight =
            (
                activity.resources.displayMetrics.heightPixels -
                    activity.dimen(R.dimen.confirmation_sheet_max_height_inset)
                ).coerceAtLeast(activity.dimen(R.dimen.confirmation_sheet_min_height))

        // The sheet starts expanded, can be dragged down to a small header, and never dismisses
        // by drag: the decision stays pending until the user taps Allow or Cancel.
        val behavior = dialog.behavior
        behavior.isFitToContents = true
        behavior.isHideable = false
        behavior.skipCollapsed = false
        behavior.peekHeight = activity.dimen(R.dimen.confirmation_sheet_peek_height)
        view.findViewById<View>(R.id.confirmHandle).setOnClickListener {
            behavior.state =
                if (behavior.state == BottomSheetBehavior.STATE_COLLAPSED) {
                    BottomSheetBehavior.STATE_EXPANDED
                } else {
                    BottomSheetBehavior.STATE_COLLAPSED
                }
        }

        var answered = false
        fun answer(allowed: Boolean) {
            if (answered) return
            answered = true
            onResult(allowed)
            dialog.dismiss()
        }
        view.findViewById<View>(R.id.confirmAllow).setOnClickListener { answer(true) }
        view.findViewById<View>(R.id.confirmCancel).setOnClickListener { answer(false) }
        dialog.setOnDismissListener {
            if (sheet === dialog) sheet = null
            if (!answered) {
                answered = true
                onResult(false)
            }
        }
        sheet = dialog
        dialog.show()
        behavior.state = BottomSheetBehavior.STATE_EXPANDED
    }

    fun dismiss() {
        sheet?.dismiss()
        sheet = null
    }
}
