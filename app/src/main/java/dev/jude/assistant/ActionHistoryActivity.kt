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
class ActionHistoryActivity : AppCompatActivity() {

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
            insets
        }
        binding.root.requestApplyInsets()

        binding.title.typeface = resources.getFont(R.font.poppins_bold)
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
                    setTextColor(getColor(R.color.text_primary))
                    textSize = 15f
                    typeface = resources.getFont(R.font.poppins_medium)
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
                setTextColor(getColor(R.color.text_primary))
                textSize = 15f
                typeface = resources.getFont(R.font.poppins_medium)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            },
        )
        top.addView(
            TextView(this).apply {
                text = timeFormat.format(Date(entry.at))
                setTextColor(getColor(R.color.text_muted))
                textSize = 12f
                typeface = resources.getFont(R.font.poppins_regular)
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
                setBackgroundResource(
                    if (entry.ok) R.drawable.bg_action_dot_ok else R.drawable.bg_action_dot_fail,
                )
                layoutParams = LinearLayout.LayoutParams(dp(5), dp(5)).apply {
                    marginEnd = dp(8)
                }
            },
        )
        detail.addView(
            TextView(this).apply {
                text = entry.summary.ifBlank { if (entry.ok) "Completed" else "Failed" }
                setTextColor(getColor(if (entry.ok) R.color.text_secondary else R.color.danger))
                textSize = 12f
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                typeface = resources.getFont(R.font.poppins_regular)
            },
        )
        row.addView(detail)

        content.addView(row)
        content.addView(
            android.view.View(this).apply {
                setBackgroundColor(getColor(R.color.stroke))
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
                setTextColor(getColor(R.color.danger))
                textSize = 15f
                typeface = resources.getFont(R.font.poppins_medium)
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
    }

    private fun addSection(title: String) {
        val label = TextView(this).apply {
            text = title
            setTextColor(getColor(R.color.text_muted))
            textSize = 10f
            letterSpacing = 0.16f
            typeface = resources.getFont(R.font.poppins_semibold)
            setPadding(0, dp(24), 0, dp(6))
        }
        binding.content.addView(label)
    }

    private fun subtitleView(text: String): TextView = TextView(this).apply {
        this.text = text
        setTextColor(getColor(R.color.text_secondary))
        textSize = 12f
        setPadding(0, dp(2), dp(12), 0)
        typeface = resources.getFont(R.font.poppins_regular)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
