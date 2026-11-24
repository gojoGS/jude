package dev.jude.assistant

import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.updatePadding
import dev.jude.assistant.databinding.ActivityActionHistoryBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The last 50 phone actions, most recent first. Read-only except for clearing. */
class ActionHistoryActivity : JudeActivity() {

    private lateinit var binding: ActivityActionHistoryBinding
    private val timeFormat = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)
        binding = ActivityActionHistoryBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.root.setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            binding.header.updatePadding(top = bars.top + dp(10))
            binding.content.updatePadding(bottom = bars.bottom + dp(32))
            insets
        }
        binding.root.requestApplyInsets()

        binding.title.typeface = judeType.title
        binding.back.setOnClickListener { finish() }
        render()
    }

    private fun render() {
        val content = binding.content
        content.removeAllViews()
        val entries = EventLog.actionHistory(this)

        if (entries.isEmpty()) {
            content.addView(
                TextView(this).apply {
                    text = "No actions yet."
                    setTextColor(judePalette.textPrimary)
                    textSize = 15f
                    typeface = judeType.bodyStrong
                    setPadding(0, dp(24), 0, dp(6))
                },
            )
            content.addView(
                subtitleView(
                    "Timers, alarms, flashlight, and other phone actions will appear here after Jude runs them.",
                ),
            )
            return
        }

        addSection("RECENT")
        for (entry in entries) addEntry(content, entry)

        addSection("HISTORY")
        addClearRow(entries.size)
    }

    private fun addEntry(content: LinearLayout, entry: ActionLogEntry) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(13), 0, dp(13))
        }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(
            TextView(this).apply {
                text = ActionCopy.label(entry.tool)
                setTextColor(judePalette.textPrimary)
                textSize = 15f
                typeface = judeType.bodyStrong
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            },
        )
        top.addView(
            TextView(this).apply {
                text = timeFormat.format(Date(entry.at))
                setTextColor(judePalette.textMuted)
                textSize = 12f
                typeface = judeType.body
            },
        )
        row.addView(top)

        val detail = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, 0)
        }
        detail.addView(
            android.view.View(this).apply {
                background = judeSkin.dot(
                    if (entry.ok) judePalette.accentAlt else judePalette.danger,
                )
                layoutParams = LinearLayout.LayoutParams(dp(5), dp(5)).apply {
                    marginEnd = dp(8)
                }
            },
        )
        detail.addView(
            TextView(this).apply {
                text = entry.summary.ifBlank { if (entry.ok) "Completed" else "Failed" }
                setTextColor(if (entry.ok) judePalette.textSecondary else judePalette.danger)
                textSize = 12f
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                typeface = judeType.body
            },
        )
        row.addView(detail)

        content.addView(row)
        content.addView(
            android.view.View(this).apply {
                setBackgroundColor(judePalette.stroke)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(1),
                )
            },
        )
    }

    private fun addClearRow(count: Int) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(14), 0, dp(14))
            isClickable = true
            isFocusable = true
        }
        val selectable = TypedValue()
        if (theme.resolveAttribute(android.R.attr.selectableItemBackground, selectable, true)) {
            row.setBackgroundResource(selectable.resourceId)
        }
        row.addView(
            TextView(this).apply {
                text = "Clear action history"
                setTextColor(judePalette.danger)
                textSize = 15f
                typeface = judeType.bodyStrong
            },
        )
        row.addView(
            subtitleView(
                "Removes $count ${if (count == 1) "entry" else "entries"} from this phone. It does not undo anything.",
            ),
        )
        row.setOnClickListener { confirmClear() }
        binding.content.addView(row)
    }

    private fun confirmClear() {
        AlertDialog.Builder(this)
            .setTitle("Clear action history?")
            .setMessage("This only removes the local list. Actions already taken are not undone.")
            .setPositiveButton("Clear") { _, _ ->
                EventLog.clearActions(this)
                render()
                Toast.makeText(this, "Action history cleared.", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancel", null)
            .show()
            .also { judeSkin.applyDialog(it) }
    }

    private fun addSection(title: String) {
        val label = TextView(this).apply {
            text = title
            setTextColor(judePalette.textMuted)
            textSize = 10f
            letterSpacing = 0.16f
            typeface = judeType.ui
            setPadding(0, dp(24), 0, dp(6))
        }
        binding.content.addView(label)
    }

    private fun subtitleView(text: String): TextView = TextView(this).apply {
        this.text = text
        setTextColor(judePalette.textSecondary)
        textSize = 12f
        setPadding(0, dp(2), dp(12), 0)
        typeface = judeType.body
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}



