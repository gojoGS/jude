package dev.jude.assistant

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Paint
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Builds the Knowledge tab in code, following the settings row grammar: uppercase section headers
 * with a count, plain rows, and a small link-style action at the end of the row.
 */
class KnowledgeView(
    private val activity: Activity,
    private val content: LinearLayout,
) {

    interface Listener {
        fun onAcceptSuggestion(suggestion: KnowledgeSuggestion)

        fun onEditSuggestion(suggestion: KnowledgeSuggestion)

        fun onDismissSuggestion(suggestion: KnowledgeSuggestion)

        fun onEditMemory(memory: KnowledgeMemory)

        fun onDeleteMemory(memory: KnowledgeMemory)

        fun onEditNote(note: KnowledgeNote)

        fun onDeleteNote(note: KnowledgeNote)

        fun onAddNote()

        fun onAddListItem(list: KnowledgeList)

        fun onToggleItem(list: KnowledgeList, item: KnowledgeItem, done: Boolean)

        fun onDeleteItem(list: KnowledgeList, item: KnowledgeItem)

        fun onCancelReminder(reminder: Reminder)

        fun onRetry()
    }

    var listener: Listener? = null

    private val palette = JudePalette(activity)
    private val type = JudeType(activity)
    private val skin = JudeSkin(activity)
    private val density = activity.resources.displayMetrics.density

    fun render(
        snapshot: KnowledgeSnapshot?,
        reminders: List<Reminder>,
        loading: Boolean,
        error: String?,
    ) {
        content.removeAllViews()
        if (error != null) addError(error)

        if (snapshot == null) {
            if (loading) addParagraph("Loading knowledge…")
        } else {
            addSuggestions(snapshot.suggestions)
            addMemories(snapshot.memories)
            addNotes(snapshot.notes)
            addLists(snapshot.lists)
        }
        addTimers(reminders)
    }

    // ----------------------------------------------------------- suggestions

    private fun addSuggestions(suggestions: List<KnowledgeSuggestion>) {
        addSection(
            title = "SUGGESTED",
            summary = if (suggestions.isEmpty()) "0 pending" else "${suggestions.size} pending",
        )
        if (suggestions.isEmpty()) {
            addEmpty("No suggestions waiting. Jude adds one when it hears a fact worth keeping.")
            return
        }
        suggestions.forEach { suggestion ->
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(10), 0, dp(10))
            }
            val titleRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            titleRow.addView(
                TextView(activity).apply {
                    text = suggestion.value
                    setTextColor(palette.textPrimary)
                    textSize = 15f
                    typeface = type.bodyStrong
                    maxLines = 3
                    ellipsize = TextUtils.TruncateAt.END
                    layoutParams = LinearLayout.LayoutParams(
                        0,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        1f,
                    )
                },
            )
            titleRow.addView(link("Accept", palette.link) { listener?.onAcceptSuggestion(suggestion) })
            titleRow.addView(link("Edit", palette.link) { listener?.onEditSuggestion(suggestion) })
            titleRow.addView(link("Dismiss", palette.danger) { listener?.onDismissSuggestion(suggestion) })
            row.addView(titleRow)
            row.addView(
                TextView(activity).apply {
                    text = suggestion.key
                    setTextColor(palette.textSecondary)
                    textSize = 12f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, dp(2), dp(12), 0)
                    typeface = type.body
                },
            )
            content.addView(row)
        }
    }

    // ------------------------------------------------------------- memories

    private fun addMemories(memories: List<KnowledgeMemory>) {
        addSection(
            title = "MEMORIES",
            summary = if (memories.isEmpty()) "0 saved" else "${memories.size} saved",
        )
        if (memories.isEmpty()) {
            addEmpty("Nothing remembered yet.")
            return
        }
        memories.forEach { memory ->
            addRow(
                title = memory.key,
                subtitle = memory.value,
                actionLabel = "Delete",
                actionColor = palette.danger,
                onAction = { listener?.onDeleteMemory(memory) },
                onClick = { listener?.onEditMemory(memory) },
            )
        }
    }

    // ---------------------------------------------------------------- notes

    private fun addNotes(notes: List<KnowledgeNote>) {
        addSection(
            title = "NOTES",
            summary = when (notes.size) {
                0 -> "0 notes"
                1 -> "1 note"
                else -> "${notes.size} notes"
            },
            actionLabel = "Add note",
            onAction = { listener?.onAddNote() },
        )
        if (notes.isEmpty()) {
            addEmpty("No notes yet.")
            return
        }
        notes.forEach { note ->
            addRow(
                title = note.title,
                subtitle = note.body,
                actionLabel = "Delete",
                actionColor = palette.danger,
                onAction = { listener?.onDeleteNote(note) },
                onClick = { listener?.onEditNote(note) },
            )
        }
    }

    // ---------------------------------------------------------------- lists

    private fun addLists(lists: List<KnowledgeList>) {
        val remaining = lists.sumOf { list -> list.items.count { item -> !item.done } }
        val listWord = if (lists.size == 1) "list" else "lists"
        addSection(
            title = "LISTS",
            summary = when {
                lists.isEmpty() -> "0 lists"
                remaining == 0 -> "${lists.size} $listWord · all done"
                else -> "${lists.size} $listWord · $remaining left"
            },
        )
        if (lists.isEmpty()) {
            addEmpty("No lists yet.")
            return
        }
        lists.forEach { list ->
            addListHeader(list)
            if (list.items.isEmpty()) {
                addEmpty("This list is empty.")
            } else {
                list.items.forEach { item -> addItemRow(list, item) }
            }
        }
    }

    private fun addListHeader(list: KnowledgeList) {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(16), 0, dp(2))
        }
        row.addView(
            TextView(activity).apply {
                text = list.name
                setTextColor(palette.textPrimary)
                textSize = 15f
                typeface = type.bodyStrong
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f,
                )
            },
        )
        val left = list.items.count { !it.done }
        if (list.items.isNotEmpty()) {
            row.addView(
                TextView(activity).apply {
                    text = "$left left"
                    setTextColor(palette.textMuted)
                    textSize = 11f
                    typeface = type.ui
                    setPadding(dp(8), 0, 0, 0)
                },
            )
        }
        row.addView(link("Add item", palette.link) { listener?.onAddListItem(list) })
        content.addView(row)
    }

    private fun addItemRow(list: KnowledgeList, item: KnowledgeItem) {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(4))
        }
        val check = CheckBox(activity).apply {
            isChecked = item.done
            buttonTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(palette.accent, palette.textMuted),
            )
            contentDescription = if (item.done) "Mark ${item.text} undone" else "Mark ${item.text} done"
            setOnCheckedChangeListener { _, checked ->
                if (checked != item.done) listener?.onToggleItem(list, item, checked)
            }
        }
        row.addView(check)
        row.addView(
            TextView(activity).apply {
                text = item.text
                setTextColor(if (item.done) palette.textMuted else palette.textPrimary)
                textSize = 14f
                typeface = type.body
                paintFlags = if (item.done) paintFlags or Paint.STRIKE_THRU_TEXT_FLAG else paintFlags
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f,
                )
            },
        )
        row.addView(link("Remove", palette.danger) { listener?.onDeleteItem(list, item) })
        content.addView(row)
    }

    // ------------------------------------------------------- timers/alarms

    private fun addTimers(reminders: List<Reminder>) {
        addSection(
            title = "TIMERS & ALARMS",
            summary = if (reminders.isEmpty()) "0 scheduled" else "${reminders.size} scheduled",
        )
        if (reminders.isEmpty()) {
            addEmpty("No timers or alarms.")
            return
        }
        reminders.forEach { reminder ->
            val alarm = reminder.kind == "alarm"
            val label = reminder.label.trim()
            val whenText = SimpleDateFormat(
                if (alarm) "EEE HH:mm" else "HH:mm",
                Locale.getDefault(),
            ).format(Date(reminder.triggerAt))
            addRow(
                title = label.ifEmpty { if (alarm) "Alarm" else "Timer" },
                subtitle = if (label.isEmpty()) whenText else "${if (alarm) "Alarm" else "Timer"} · $whenText",
                actionLabel = "Cancel",
                actionColor = palette.danger,
                onAction = { listener?.onCancelReminder(reminder) },
            )
        }
    }

    // --------------------------------------------------------------- pieces

    private fun addSection(
        title: String,
        summary: String,
        actionLabel: String? = null,
        onAction: (() -> Unit)? = null,
    ) {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(24), 0, dp(2))
        }
        row.addView(
            TextView(activity).apply {
                text = title
                setTextColor(palette.textMuted)
                textSize = 10f
                letterSpacing = 0.16f
                typeface = type.ui
            },
        )
        row.addView(
            TextView(activity).apply {
                text = summary
                setTextColor(palette.textMuted)
                textSize = 10f
                letterSpacing = 0.08f
                gravity = Gravity.END
                typeface = type.ui
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f,
                )
            },
        )
        if (actionLabel != null && onAction != null) {
            row.addView(link(actionLabel, palette.link, onAction))
        }
        content.addView(row)
    }

    private fun addRow(
        title: String,
        subtitle: String,
        actionLabel: String? = null,
        actionColor: Int = palette.link,
        onAction: (() -> Unit)? = null,
        onClick: (() -> Unit)? = null,
    ) {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, dp(10))
            if (onClick != null) {
                isClickable = true
                isFocusable = true
                val selectable = TypedValue()
                if (activity.theme.resolveAttribute(
                        android.R.attr.selectableItemBackground,
                        selectable,
                        true,
                    )
                ) {
                    setBackgroundResource(selectable.resourceId)
                }
            }
        }
        val titleRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(
            TextView(activity).apply {
                text = title
                setTextColor(palette.textPrimary)
                textSize = 15f
                typeface = type.bodyStrong
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f,
                )
            },
        )
        if (actionLabel != null && onAction != null) {
            titleRow.addView(link(actionLabel, actionColor, onAction))
        }
        row.addView(titleRow)
        row.addView(
            TextView(activity).apply {
                text = subtitle
                setTextColor(palette.textSecondary)
                textSize = 12f
                maxLines = 3
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(2), dp(12), 0)
                typeface = type.body
            },
        )
        if (onClick != null) row.setOnClickListener { onClick() }
        content.addView(row)
    }

    private fun addEmpty(text: String) {
        content.addView(
            TextView(activity).apply {
                this.text = text
                setTextColor(palette.textSecondary)
                textSize = 13f
                typeface = type.body
                setPadding(0, dp(6), 0, dp(6))
            },
        )
    }

    private fun addParagraph(text: String) {
        content.addView(
            TextView(activity).apply {
                this.text = text
                setTextColor(palette.textSecondary)
                textSize = 13f
                typeface = type.body
                setPadding(0, dp(24), 0, dp(6))
            },
        )
    }

    private fun addError(message: String) {
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = skin.partial()
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        box.addView(
            TextView(activity).apply {
                text = message
                setTextColor(palette.textPrimary)
                textSize = 13f
                typeface = type.body
                setLineSpacing(dp(2).toFloat(), 1.1f)
            },
        )
        box.addView(
            TextView(activity).apply {
                text = "Retry"
                setTextColor(palette.link)
                textSize = 13f
                typeface = type.ui
                setPadding(0, dp(8), 0, 0)
                isClickable = true
                isFocusable = true
                setOnClickListener { listener?.onRetry() }
            },
        )
        content.addView(
            box,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(8) },
        )
    }

    private fun link(label: String, color: Int, onClick: () -> Unit): TextView =
        TextView(activity).apply {
            text = label
            setTextColor(color)
            textSize = 12f
            typeface = type.ui
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(6), 0, dp(6))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

    private fun dp(value: Int): Int = (value * density).toInt()
}
