package dev.jude.assistant

import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.updatePadding
import dev.jude.assistant.databinding.ActivityConversationListBinding
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/**
 * Local conversation history. Rows are built in code so the screen keeps the settings grammar
 * without a second adapter; the store caps history, so there is never much to inflate.
 */
class ConversationListActivity : JudeActivity() {

    private lateinit var binding: ActivityConversationListBinding

    private var touchDownX = 0f
    private var touchDownY = 0f
    private var touchDownTime = 0L

    private val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val dateFormat = SimpleDateFormat("MMM d", Locale.getDefault())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The list lives to the left of the conversation: slide in from that side, leave the same way.
        overrideActivityTransition(
            OVERRIDE_TRANSITION_OPEN,
            R.anim.slide_in_from_left,
            0,
        )
        overrideActivityTransition(
            OVERRIDE_TRANSITION_CLOSE,
            0,
            R.anim.slide_out_to_left,
        )
        window.setDecorFitsSystemWindows(false)
        binding = ActivityConversationListBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.root.setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
            )
            binding.header.updatePadding(top = bars.top + dp(10))
            binding.content.updatePadding(bottom = bars.bottom + dp(32))
            insets
        }
        binding.root.requestApplyInsets()

        binding.title.typeface = judeType.title
        binding.back.setOnClickListener { finish() }
    }

    override fun onResume() {
        super.onResume()
        // Local cache first, then the authoritative backend list. A pull that changed anything
        // is rendered again; either way OpenCode titles are adopted after the merge.
        render()
        ConversationSync.pullAll(this) { _ ->
            if (isFinishing || isDestroyed) return@pullAll
            render()
            refreshTitles()
        }
    }

    /** Newest OpenCode title wins; local first-message titles fill the gap until a session exists. */
    private fun refreshTitles() {
        val connection = BackendConfig(this).connection
        if (!connection.isConfigured) return
        JudeBackend(connection.url, connection.token).sessionTitles { titles ->
            runOnUiThread {
                if (isFinishing || isDestroyed || titles.isEmpty()) return@runOnUiThread
                var changed = false
                for ((id, title) in titles) {
                    ConversationStore.updateTitle(this, id, title)?.let { updated ->
                        ConversationSync.push(this, updated)
                        changed = true
                    }
                }
                if (changed) render()
            }
        }
    }

    /** The list lives one step left of the conversation: swiping left closes it. */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchDownX = ev.x
                touchDownY = ev.y
                touchDownTime = ev.eventTime
            }
            MotionEvent.ACTION_UP -> {
                val width = binding.root.width
                val dx = ev.x - touchDownX
                val dy = ev.y - touchDownY
                val duration = ev.eventTime - touchDownTime
                if (width > 0 &&
                    duration < SWIPE_MS &&
                    dx <= -width * SWIPE_FRACTION &&
                    abs(dx) > 1.6f * abs(dy)
                ) {
                    finish()
                    return true
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun render() {
        val content = binding.content
        content.removeAllViews()

        val conversations = ConversationStore.list(this)
        val activeId = ConversationStore.activeId(this)

        addRow(
            title = "New conversation",
            subtitle = "Start a fresh thread",
            accent = true,
            active = false,
            onClick = {
                ConversationSync.push(this, ConversationStore.create(this))
                finish()
            },
        )

        addDivider()
        addSection("RECENT")

        conversations.forEachIndexed { index, conversation ->
            addRow(
                title = conversation.title,
                subtitle = summary(conversation),
                accent = false,
                active = conversation.id == activeId,
                onClick = {
                    ConversationStore.select(this, conversation.id)
                    finish()
                },
                onLongClick = if (conversation.id == activeId) {
                    null
                } else {
                    { confirmDelete(conversation) }
                },
            )
            if (index < conversations.lastIndex) addDivider()
        }
    }

    // ------------------------------------------------------------------ rows

    private fun addRow(
        title: String,
        subtitle: String,
        accent: Boolean,
        active: Boolean,
        onClick: () -> Unit,
        onLongClick: (() -> Unit)? = null,
    ) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(13), 0, dp(13))
            isClickable = true
            isFocusable = true
        }
        val selectable = TypedValue()
        if (theme.resolveAttribute(android.R.attr.selectableItemBackground, selectable, true)) {
            row.setBackgroundResource(selectable.resourceId)
        }

        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(
            TextView(this).apply {
                text = title
                setTextColor(if (accent) judePalette.link else judePalette.textPrimary)
                textSize = 16f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                typeface = judeType.title
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f,
                )
            },
        )
        if (active) {
            titleRow.addView(
                View(this).apply {
                    background = judeSkin.dot(judePalette.accentAlt)
                    layoutParams = LinearLayout.LayoutParams(dp(6), dp(6)).apply {
                        marginStart = dp(10)
                    }
                },
            )
            titleRow.addView(
                TextView(this).apply {
                    text = "Active"
                    setTextColor(judePalette.link)
                    textSize = 11f
                    letterSpacing = 0.08f
                    setPadding(dp(6), 0, 0, 0)
                    typeface = judeType.ui
                },
            )
        }
        row.addView(titleRow)
        row.addView(
            TextView(this).apply {
                text = subtitle
                setTextColor(judePalette.textSecondary)
                textSize = 12f
                setPadding(0, dp(2), dp(12), 0)
                typeface = judeType.body
            },
        )
        row.setOnClickListener { onClick() }
        if (onLongClick != null) row.setOnLongClickListener { onLongClick.invoke(); true }
        binding.content.addView(row)
    }

    private fun addDivider() {
        binding.content.addView(
            View(this).apply {
                setBackgroundColor(judePalette.stroke)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(1),
                )
            },
        )
    }

    private fun addSection(title: String) {
        binding.content.addView(
            TextView(this).apply {
                text = title
                setTextColor(judePalette.textMuted)
                textSize = 10f
                letterSpacing = 0.16f
                typeface = judeType.ui
                setPadding(0, dp(24), 0, dp(2))
            },
        )
    }

    // ------------------------------------------------------------- contents

    private fun summary(conversation: Conversation): String {
        val count = conversation.messages.count { it.chip == null }
        val turns = when (count) {
            0 -> "No messages"
            1 -> "1 message"
            else -> "$count messages"
        }
        return "$turns · ${timestamp(conversation.updatedAt)}"
    }

    private fun timestamp(at: Long): String {
        val now = Calendar.getInstance()
        val then = Calendar.getInstance().apply { timeInMillis = at }
        val today = now.get(Calendar.YEAR) == then.get(Calendar.YEAR) &&
            now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR)
        return (if (today) timeFormat else dateFormat).format(Date(at))
    }

    private fun confirmDelete(conversation: Conversation) {
        AlertDialog.Builder(this)
            .setTitle("Delete conversation?")
            .setMessage(
                "\"${conversation.title}\" and its transcript will be removed from this phone. " +
                    "This cannot be undone.",
            )
            .setPositiveButton("Delete") { _, _ ->
                if (ConversationStore.delete(this, conversation.id)) {
                    ConversationSync.delete(this, conversation.id)
                }
                render()
            }
            .setNegativeButton("Cancel", null)
            .show()
            .also { judeSkin.applyDialog(it) }
    }

    companion object {
        private const val SWIPE_FRACTION = 0.22f
        private const val SWIPE_MS = 700L
    }
}


