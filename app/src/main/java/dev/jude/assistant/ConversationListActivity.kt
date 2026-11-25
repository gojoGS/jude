package dev.jude.assistant

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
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

    private val backend by lazy {
        JudeBackend(BuildConfig.BACKEND_URL, BuildConfig.BACKEND_TOKEN)
    }

    private var touchDownX = 0f
    private var touchDownY = 0f
    private var touchDownTime = 0L
    private var touchStartedInSearch = false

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

        binding.searchFrame.background = judeSkin.input()
        binding.search.typeface = judeType.body
        binding.searchClear.imageTintList =
            android.content.res.ColorStateList.valueOf(judePalette.textSecondary)
        binding.searchClear.setOnClickListener { binding.search.setText("") }
        binding.search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                binding.searchClear.visibility =
                    if (s.isNullOrBlank()) View.GONE else View.VISIBLE
                render()
            }
        })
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

    /** Newest OpenCode title wins, unless the user renamed the conversation on this phone. */
    private fun refreshTitles() {
        if (BuildConfig.BACKEND_URL.isBlank() || BuildConfig.BACKEND_TOKEN.isBlank()) return
        backend.sessionTitles { titles ->
            runOnUiThread {
                if (isFinishing || isDestroyed || titles.isEmpty()) return@runOnUiThread
                var changed = false
                for ((id, title) in titles) {
                    if (ConversationMetaStore.titleOverride(this, id) != null) continue
                    if (ConversationStore.updateTitle(this, id, title)) changed = true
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
                touchStartedInSearch = isInsideSearch(ev.x, ev.y)
            }
            MotionEvent.ACTION_UP -> {
                val width = binding.root.width
                val dx = ev.x - touchDownX
                val dy = ev.y - touchDownY
                val duration = ev.eventTime - touchDownTime
                if (width > 0 &&
                    !touchStartedInSearch &&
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

    private fun isInsideSearch(x: Float, y: Float): Boolean {
        val frame = binding.searchFrame
        if (frame.visibility != View.VISIBLE) return false
        val location = IntArray(2)
        frame.getLocationInWindow(location)
        return x >= location[0] && x <= location[0] + frame.width &&
            y >= location[1] && y <= location[1] + frame.height
    }

    private fun render() {
        val content = binding.content
        content.removeAllViews()

        val query = binding.search.text.toString()
        val conversations = ConversationStore.list(this)
        val activeId = ConversationStore.activeId(this)
        val meta = ConversationMetaStore.meta(this)
        val entries = ConversationListModel.entries(
            conversations = conversations,
            titles = meta.titles,
            pinned = meta.pinned,
            subtitle = { summary(it) },
        )
        val visible = ConversationListModel.filter(entries, query)

        addRow(
            title = "New conversation",
            subtitle = "Start a fresh thread",
            accent = true,
            active = false,
            pinned = false,
            onClick = {
                ConversationStore.create(this)
                finish()
            },
        )

        addDivider()
        addSection(if (query.isBlank()) "RECENT" else "RESULTS")

        if (visible.isEmpty()) {
            if (query.isNotBlank()) addNoMatches(query)
            return
        }

        visible.forEachIndexed { index, entry ->
            addRow(
                title = entry.title,
                subtitle = entry.subtitle,
                accent = false,
                active = entry.conversation.id == activeId,
                pinned = entry.pinned,
                onClick = {
                    ConversationStore.select(this, entry.conversation.id)
                    finish()
                },
                onLongClick = { showActions(entry, active = entry.conversation.id == activeId) },
            )
            if (index < visible.lastIndex) addDivider()
        }
    }

    // ------------------------------------------------------------------ rows

    private fun addRow(
        title: String,
        subtitle: String,
        accent: Boolean,
        active: Boolean,
        pinned: Boolean,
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
        if (pinned) {
            titleRow.addView(
                View(this).apply {
                    background = judeSkin.dot(judePalette.accent)
                    layoutParams = LinearLayout.LayoutParams(dp(6), dp(6)).apply {
                        marginStart = dp(10)
                    }
                },
            )
            titleRow.addView(
                TextView(this).apply {
                    text = "Pinned"
                    setTextColor(judePalette.textMuted)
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

    private fun addNoMatches(query: String) {
        binding.content.addView(
            TextView(this).apply {
                text = "No conversations match \"$query\"."
                setTextColor(judePalette.textPrimary)
                textSize = 15f
                typeface = judeType.bodyStrong
                setPadding(0, dp(24), 0, dp(6))
            },
        )
        binding.content.addView(
            TextView(this).apply {
                text = "Try another word, or clear the search to see every conversation."
                setTextColor(judePalette.textSecondary)
                textSize = 13f
                typeface = judeType.body
                setPadding(0, 0, 0, dp(14))
            },
        )
        binding.content.addView(
            TextView(this).apply {
                text = "Clear search"
                setTextColor(judePalette.link)
                textSize = 13f
                typeface = judeType.ui
                setPadding(0, dp(4), 0, dp(4))
                isClickable = true
                isFocusable = true
                setOnClickListener { binding.search.setText("") }
            },
        )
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
        val base = "$turns · ${timestamp(conversation.updatedAt)}"
        val usage = UsageFormat.conversationTotal(
            costUsd = conversation.costUsd,
            inputTokens = conversation.inputTokens + conversation.cachedInputTokens,
            outputTokens = conversation.outputTokens,
        )
        return if (usage == null) base else "$base · $usage"
    }

    private fun timestamp(at: Long): String {
        val now = Calendar.getInstance()
        val then = Calendar.getInstance().apply { timeInMillis = at }
        val today = now.get(Calendar.YEAR) == then.get(Calendar.YEAR) &&
            now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR)
        return (if (today) timeFormat else dateFormat).format(Date(at))
    }

    // --------------------------------------------------------------- actions

    private fun showActions(entry: ConversationListEntry, active: Boolean) {
        val options = mutableListOf("Rename", if (entry.pinned) "Unpin" else "Pin", "Share transcript")
        if (!active) options += "Delete"
        AlertDialog.Builder(this)
            .setTitle(entry.title)
            .setItems(options.toTypedArray()) { _, which ->
                when (options[which]) {
                    "Rename" -> showRenameDialog(entry)
                    "Pin", "Unpin" -> {
                        ConversationMetaStore.setPinned(
                            this,
                            entry.conversation.id,
                            !entry.pinned,
                        )
                        render()
                    }
                    "Share transcript" -> shareTranscript(entry)
                    "Delete" -> confirmDelete(entry.conversation, entry.title)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
            .also { judeSkin.applyDialog(it) }
    }

    private fun showRenameDialog(entry: ConversationListEntry) {
        val input = EditText(this).apply {
            setText(entry.title)
            setSelection(entry.title.length)
            setSingleLine()
            setTextColor(judePalette.textPrimary)
            setHintTextColor(judePalette.textMuted)
            typeface = judeType.body
            background = judeSkin.input()
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Rename conversation")
            .setView(input, dp(20), dp(8), dp(20), 0)
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val title = input.text.toString()
                ConversationMetaStore.setTitleOverride(
                    this,
                    entry.conversation.id,
                    title,
                )
                dialog.dismiss()
                render()
                // Clearing the override falls back to the synced title, which may have moved on.
                if (title.isBlank()) refreshTitles()
            }
        }
        dialog.setOnDismissListener { input.clearFocus() }
        dialog.show()
        judeSkin.applyDialog(dialog)
        input.requestFocus()
    }

    private fun shareTranscript(entry: ConversationListEntry) {
        val text = ConversationExport.build(
            title = entry.title,
            updatedAt = entry.conversation.updatedAt,
            messages = entry.conversation.messages,
        )
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, entry.title)
            putExtra(Intent.EXTRA_TEXT, text)
        }
        try {
            startActivity(Intent.createChooser(send, "Share conversation"))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "No app can share this conversation", Toast.LENGTH_SHORT).show()
        }
    }

    private fun confirmDelete(conversation: Conversation, title: String) {
        AlertDialog.Builder(this)
            .setTitle("Delete conversation?")
            .setMessage(
                "\"$title\" and its transcript will be removed from this phone. " +
                    "This cannot be undone.",
            )
            .setPositiveButton("Delete") { _, _ ->
                ConversationStore.delete(this, conversation.id)
                render()
            }
            .setNegativeButton("Cancel", null)
            .show()
            .also { judeSkin.applyDialog(it) }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val SWIPE_FRACTION = 0.22f
        private const val SWIPE_MS = 700L
    }
}
