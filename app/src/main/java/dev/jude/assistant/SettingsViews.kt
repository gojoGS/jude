package dev.jude.assistant

import android.app.Activity
import android.content.res.ColorStateList
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.updatePadding
import com.google.android.material.switchmaterial.SwitchMaterial

/**
 * Shared row builders for the settings screens. Every settings screen uses the same header,
 * scroll content, and row grammar, so a later option only adds a row instead of copying layout
 * code.
 */
class SettingsViews(
    private val activity: Activity,
    root: View,
    header: View,
    title: TextView,
    back: View,
    private val content: LinearLayout,
) {

    private val palette = JudePalette(activity)
    private val type = JudeType(activity)

    fun dp(value: Int): Int = activity.dp(value)

    init {
        root.setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
            )
            header.updatePadding(top = bars.top + activity.dimen(R.dimen.space_10))
            content.updatePadding(bottom = bars.bottom + activity.dimen(R.dimen.space_32))
            insets
        }
        root.requestApplyInsets()
        title.typeface = type.title
        back.setOnClickListener { activity.finish() }
    }

    fun section(title: String) {
        content.addView(
            TextView(activity).apply {
                text = title
                setTextColor(palette.textMuted)
                textSize = 10f
                letterSpacing = 0.16f
                typeface = type.ui
                setPadding(
                    0,
                    activity.dimen(R.dimen.space_24),
                    0,
                    activity.dimen(R.dimen.space_6),
                )
            },
        )
    }

    fun titleView(text: String): TextView = TextView(activity).apply {
        this.text = text
        setTextColor(palette.textPrimary)
        textSize = 15f
        typeface = type.bodyStrong
    }

    fun subtitleView(text: String): TextView = TextView(activity).apply {
        this.text = text
        setTextColor(palette.textSecondary)
        textSize = 12f
        setPadding(
            0,
            activity.dimen(R.dimen.space_2),
            activity.dimen(R.dimen.space_12),
            0,
        )
        typeface = type.body
    }

    /** Secondary body text for setup steps and section explanations. */
    fun paragraph(text: String): TextView {
        val view = TextView(activity).apply {
            this.text = text
            setTextColor(palette.textSecondary)
            textSize = 12f
            setPadding(0, activity.dimen(R.dimen.space_6), 0, 0)
            setLineSpacing(activity.dimen(R.dimen.space_3).toFloat(), 1.15f)
            typeface = type.body
        }
        content.addView(view)
        return view
    }

    fun switchRow(
        title: String,
        subtitle: String,
        checked: Boolean,
        onChange: (Boolean) -> Unit,
    ) {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(
                0,
                activity.dimen(R.dimen.space_10),
                0,
                activity.dimen(R.dimen.space_10),
            )
        }
        val texts = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        texts.addView(titleView(title))
        if (subtitle.isNotEmpty()) texts.addView(subtitleView(subtitle))
        row.addView(texts)

        val toggle = SwitchMaterial(activity).apply {
            isChecked = checked
            thumbTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(palette.accent, palette.textMuted),
            )
            trackTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(palette.accent, palette.trackOff),
            )
            setOnCheckedChangeListener { _, value -> onChange(value) }
        }
        row.addView(toggle)
        content.addView(row)
    }

    /**
     * A labeled single-line field for settings that need text input. The label stays visible when
     * the field is empty, and the hint shows the expected shape without becoming the value.
     */
    fun textField(label: String, value: String, hint: String, inputType: Int): EditText {
        content.addView(titleView(label))
        val field = EditText(activity).apply {
            setText(value)
            this.hint = hint
            this.inputType = inputType
            setSingleLine()
            textSize = 14f
            typeface = type.body
            setTextColor(palette.textPrimary)
            setHintTextColor(palette.textMuted)
        }
        content.addView(field)
        return field
    }

    fun buttonRow(title: String, subtitle: String, onClick: () -> Unit) {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                0,
                activity.dimen(R.dimen.space_12),
                0,
                activity.dimen(R.dimen.space_12),
            )
            isClickable = true
            isFocusable = true
        }
        val selectable = TypedValue()
        if (activity.theme.resolveAttribute(
                android.R.attr.selectableItemBackground,
                selectable,
                true,
            )
        ) {
            row.setBackgroundResource(selectable.resourceId)
        }
        row.addView(titleView(title))
        row.addView(subtitleView(subtitle))
        row.setOnClickListener { onClick() }
        content.addView(row)
    }

    /** A row that reads like the others but is not tappable, for version and static facts. */
    fun infoRow(title: String, subtitle: String) {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                0,
                activity.dimen(R.dimen.space_12),
                0,
                activity.dimen(R.dimen.space_12),
            )
        }
        row.addView(titleView(title))
        row.addView(subtitleView(subtitle))
        content.addView(row)
    }
}

