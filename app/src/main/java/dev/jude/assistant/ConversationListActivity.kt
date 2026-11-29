package dev.jude.assistant

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.inputmethod.InputMethodManager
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
import dev.jude.contracts.ListDto
import dev.jude.contracts.ListItemDto
import dev.jude.contracts.MemoryDto
import dev.jude.contracts.MemorySuggestionDto
import dev.jude.contracts.NoteDto
import java.text.SimpleDateFormat
import java.time.ZoneId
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
    private lateinit var knowledgeView: KnowledgeView

    private val backend by lazy { JudeBackend(BackendConfig(this).connection) }

    private var knowledgeApi: KnowledgeApi? = null

    // Set in onCreate: a field initializer runs before the activity has a usable context, and
    // BackendConfig reads SharedPreferences through it.
    private var knowledgeGeneration = -1
    private var knowledgeSnapshot: KnowledgeSnapshot? = null
    private var knowledgeError: String? = null
    private var knowledgeLoading = false

    private var tab = Tab.CHATS

    private val reminderStore by lazy { ReminderStore(this) }
    private val reminderScheduler by lazy { ReminderScheduler(this) }

    private var touchDownX = 0f
    private var touchDownY = 0f
    private var touchDownTime = 0L
    private var touchStartedInSearch = false

    private val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val dateFormat = SimpleDateFormat("MMM d", Locale.getDefault())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        knowledgeGeneration = BackendConfig(this).generation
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
            binding.header.updatePadding(top = bars.top + dimen(R.dimen.space_10))
            binding.content.updatePadding(bottom = bars.bottom + dimen(R.dimen.space_32))
            binding.knowledgeContent.updatePadding(bottom = bars.bottom + dimen(R.dimen.space_32))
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

        knowledgeView = KnowledgeView(this, binding.knowledgeContent).apply {
            listener = knowledgeListener
        }
        binding.chatsTabRow.setOnClickListener { selectTab(Tab.CHATS) }
        binding.knowledgeTabRow.setOnClickListener { selectTab(Tab.KNOWLEDGE) }
        selectTab(Tab.CHATS)
    }

    override fun onResume() {
        super.onResume()
        // A "New conversation" the user never used is not history: an untouched thread is dropped
        // when the list opens, even the one they are in.
        ConversationStore.pruneEmpty(this, keepId = null)
        if (tab == Tab.KNOWLEDGE) {
            loadKnowledge()
            return
        }
        // Draw the local cache, then the authoritative backend list. A pull that changed anything
        // is rendered again; either way OpenCode titles are adopted after the merge.
        render()
        ConversationSync.pullAll(this) { _ ->
            if (isFinishing || isDestroyed) return@pullAll
            render()
            refreshTitles()
        }
    }

    // ------------------------------------------------------------- knowledge

    private fun selectTab(next: Tab) {
        tab = next
        val chats = next == Tab.CHATS
        binding.title.text = if (chats) "Conversations" else "Knowledge"
        binding.chatsPane.visibility = if (chats) View.VISIBLE else View.GONE
        binding.knowledgeScroll.visibility = if (chats) View.GONE else View.VISIBLE
        binding.chatsTabRow.isSelected = chats
        binding.knowledgeTabRow.isSelected = !chats
        binding.chatsTab.setTextColor(if (chats) judePalette.textPrimary else judePalette.textMuted)
        binding.knowledgeTab.setTextColor(if (chats) judePalette.textMuted else judePalette.textPrimary)
        binding.chatsTab.typeface = if (chats) judeType.bodyStrong else judeType.body
        binding.knowledgeTab.typeface = if (chats) judeType.body else judeType.bodyStrong
        binding.chatsDot.visibility = if (chats) View.VISIBLE else View.GONE
        binding.knowledgeDot.visibility = if (chats) View.GONE else View.VISIBLE
        binding.search.clearFocus()
        if (!chats) {
            getSystemService(InputMethodManager::class.java)
                ?.hideSoftInputFromWindow(binding.search.windowToken, 0)
            loadKnowledge()
        }
    }

    /** Rebuilds the API when the pairing changes so a fresh token is never missed. */
    private fun currentKnowledgeApi(): KnowledgeApi {
        val generation = BackendConfig(this).generation
        if (knowledgeApi == null || generation != knowledgeGeneration) {
            knowledgeGeneration = generation
            knowledgeApi = KnowledgeApi(BackendConfig(this).connection)
            knowledgeSnapshot = null
        }
        return knowledgeApi!!
    }

    private fun loadKnowledge() {
        if (knowledgeLoading) return
        if (!BackendConfig(this).isConfigured) {
            knowledgeLoading = false
            knowledgeSnapshot = null
            knowledgeError = "Not paired. Open Settings → Connection to pair with your laptop."
            renderKnowledge()
            return
        }
        knowledgeLoading = true
        knowledgeError = null
        renderKnowledge()
        currentKnowledgeApi().load { result ->
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                knowledgeLoading = false
                result.fold(
                    onSuccess = {
                        knowledgeSnapshot = it
                        knowledgeError = null
                    },
                    onFailure = {
                        knowledgeError = "Can't reach the laptop. Check the connection, then retry."
                        EventLog.add("Knowledge load failure: ${it.message}")
                    },
                )
                renderKnowledge()
            }
        }
    }

    private fun renderKnowledge() {
        knowledgeView.render(
            snapshot = knowledgeSnapshot,
            reminders = reminderStore.all(),
            loading = knowledgeLoading,
            error = knowledgeError,
        )
    }

    private val knowledgeListener = object : KnowledgeView.Listener {
        override fun onAcceptSuggestion(suggestion: MemorySuggestionDto) {
            knowledgeRequest { it.acceptSuggestion(suggestion.id, null) { result -> finishMutation(result) } }
        }

        override fun onEditSuggestion(suggestion: MemorySuggestionDto) = showSuggestionDialog(suggestion)

        override fun onDismissSuggestion(suggestion: MemorySuggestionDto) {
            knowledgeRequest { it.dismissSuggestion(suggestion.id) { result -> finishMutation(result) } }
        }

        override fun onEditMemory(memory: MemoryDto) = showMemoryDialog(memory)

        override fun onDeleteMemory(memory: MemoryDto) = confirmDestructive(
            "Delete memory?",
            "\"${memory.key}\" will no longer be remembered.",
        ) {
            knowledgeRequest { it.deleteMemory(memory.key) { result -> finishMutation(result) } }
        }

        override fun onEditNote(note: NoteDto) = showNoteDialog(note)

        override fun onDeleteNote(note: NoteDto) = confirmDestructive(
            "Delete note?",
            "\"${note.title}\" will be removed. This cannot be undone.",
        ) {
            knowledgeRequest { it.deleteNote(note.title) { result -> finishMutation(result) } }
        }

        override fun onAddNote() = showNoteDialog(null)

        override fun onAddListItem(list: ListDto) = showAddItemDialog(list)

        override fun onToggleItem(list: ListDto, item: ListItemDto, done: Boolean) {
            knowledgeRequest { it.setItemDone(list.name, item.id, done) { result -> finishMutation(result) } }
        }

        override fun onDeleteItem(list: ListDto, item: ListItemDto) {
            knowledgeRequest { it.deleteItem(list.name, item.id) { result -> finishMutation(result) } }
        }

        override fun onAddReminder() = showReminderDialog(null)

        override fun onEditReminder(reminder: Reminder) = showReminderDialog(reminder)

        override fun onToggleReminder(reminder: Reminder, done: Boolean) {
            val now = System.currentTimeMillis()
            val updated = ReminderLogic.markDone(reminder, done, now)
            reminderScheduler.cancel(reminder.id)
            reminderStore.update(updated)
            if (!done) armReminder(updated)
            renderKnowledge()
        }

        override fun onDeleteReminder(reminder: Reminder) = confirmDestructive(
            "Delete reminder?",
            "\"${reminder.label.ifBlank { "This reminder" }}\" will be removed. This cannot be undone.",
        ) {
            reminderScheduler.cancel(reminder.id)
            reminderStore.remove(reminder.id)
            renderKnowledge()
        }

        override fun onCancelReminder(reminder: Reminder) {
            reminderScheduler.cancel(reminder.id)
            reminderStore.remove(reminder.id)
            renderKnowledge()
        }

        override fun onRetry() = loadKnowledge()
    }

    private fun knowledgeRequest(block: (KnowledgeApi) -> Unit) {
        val api = currentKnowledgeApi()
        if (!api.isConfigured) {
            Toast.makeText(
                this,
                "Not paired. Open Settings → Connection.",
                Toast.LENGTH_SHORT,
            ).show()
            return
        }
        block(api)
    }

    private fun finishMutation(result: Result<Unit>) {
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            result.fold(
                onSuccess = { loadKnowledge() },
                onFailure = {
                    Toast.makeText(
                        this,
                        "Couldn't save the change: ${it.message}",
                        Toast.LENGTH_SHORT,
                    ).show()
                },
            )
        }
    }

    private fun showMemoryDialog(memory: MemoryDto) {
        val input = inputField(memory.value, "Value", multiline = true)
        dialogWithInput("Edit memory", memory.key, input) { value ->
            knowledgeRequest {
                it.updateMemory(memory.key, value) { result -> finishMutation(result) }
            }
        }
    }

    /** The same prefilled value dialog, but saving accepts the suggestion with the edited text. */
    private fun showSuggestionDialog(suggestion: MemorySuggestionDto) {
        val input = inputField(suggestion.value, "Value", multiline = true)
        dialogWithInput("Edit suggestion", suggestion.key, input) { value ->
            knowledgeRequest {
                it.acceptSuggestion(suggestion.id, value) { result -> finishMutation(result) }
            }
        }
    }

    private fun showNoteDialog(note: NoteDto?) {
        val title = inputField(note?.title.orEmpty(), "Title")
        val body = inputField(note?.body.orEmpty(), "Note", multiline = true)
        val fields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(title)
            addView(
                body,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(8) },
            )
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(if (note == null) "New note" else "Edit note")
            .setView(fields, dp(20), dp(8), dp(20), 0)
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val newTitle = title.text.toString().trim()
                val newBody = body.text.toString().trim()
                if (newTitle.isEmpty() || newBody.isEmpty()) {
                    Toast.makeText(this, "A note needs a title and a body.", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                dialog.dismiss()
                knowledgeRequest { api ->
                    if (note == null || note.title == newTitle) {
                        api.saveNote(newTitle, newBody) { result -> finishMutation(result) }
                    } else {
                        // Notes are keyed by title: save the renamed copy, then drop the old title.
                        api.saveNote(newTitle, newBody) { saved ->
                            if (saved.isFailure) {
                                finishMutation(saved)
                            } else {
                                api.deleteNote(note.title) { removed -> finishMutation(removed) }
                            }
                        }
                    }
                }
            }
        }
        dialog.setOnDismissListener {
            title.clearFocus()
            body.clearFocus()
        }
        dialog.show()
        judeSkin.applyDialog(dialog)
        title.requestFocus()
    }

    private fun showAddItemDialog(list: ListDto) {
        val input = inputField("", "Item")
        dialogWithInput("Add to ${list.name}", null, input) { text ->
            knowledgeRequest {
                it.addListItem(list.name, text) { result -> finishMutation(result) }
            }
        }
    }

    // -------------------------------------------------------------- reminders

    /**
     * One editor for adding and editing: text, note, date, time, and repeat days. Saving rewrites
     * the single stored row, cancels its old alarm, and arms the new due time.
     */
    private fun showReminderDialog(existing: Reminder?) {
        val zone = ZoneId.systemDefault()
        val now = System.currentTimeMillis()
        val selected = Calendar.getInstance().apply {
            timeInMillis = existing?.triggerAt ?: (now + 60 * 60_000L)
            if (existing == null) {
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
                val minute = get(Calendar.MINUTE)
                add(Calendar.MINUTE, (5 - minute % 5) % 5)
            }
        }
        var days = existing?.days.orEmpty().toMutableList()
        val dayNames = arrayOf("Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat")
        val dateFormat = SimpleDateFormat("EEE, MMM d", Locale.getDefault())

        val title = inputField(existing?.label.orEmpty(), "What do you need to do?")
        val note = inputField(existing?.note.orEmpty(), "Note", multiline = true)
        val dateRow = pickerRow()
        val timeRow = pickerRow()
        val repeatRow = pickerRow()

        fun refresh() {
            dateRow.text = "Date · ${dateFormat.format(selected.time)}"
            timeRow.text = "Time · ${SimpleDateFormat("HH:mm", Locale.getDefault()).format(selected.time)}"
            repeatRow.text = "Repeat · ${ReminderLogic.repeatText(days)}"
        }
        refresh()

        dateRow.setOnClickListener {
            DatePickerDialog(
                this,
                { _, year, month, day ->
                    selected.set(year, month, day)
                    refresh()
                },
                selected.get(Calendar.YEAR),
                selected.get(Calendar.MONTH),
                selected.get(Calendar.DAY_OF_MONTH),
            ).show()
        }
        timeRow.setOnClickListener {
            TimePickerDialog(
                this,
                { _, hour, minute ->
                    selected.set(Calendar.HOUR_OF_DAY, hour)
                    selected.set(Calendar.MINUTE, minute)
                    refresh()
                },
                selected.get(Calendar.HOUR_OF_DAY),
                selected.get(Calendar.MINUTE),
                true,
            ).show()
        }
        repeatRow.setOnClickListener {
            val checked = BooleanArray(7) { index -> (index + 1) in days }
            AlertDialog.Builder(this)
                .setTitle("Repeat")
                .setMultiChoiceItems(dayNames, checked) { _, _, _ -> }
                .setPositiveButton("Done") { _, _ ->
                    days = checked.withIndex()
                        .filter { it.value }
                        .map { it.index + 1 }
                        .toMutableList()
                    refresh()
                }
                .setNegativeButton("Cancel", null)
                .show()
                .also { judeSkin.applyDialog(it) }
        }

        val fields = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(title)
            addView(
                note,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ).apply { topMargin = dp(8) },
            )
            for (row in listOf(dateRow, timeRow, repeatRow)) {
                addView(
                    row,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { topMargin = dp(8) },
                )
            }
        }

        val dialog = AlertDialog.Builder(this)
            .setTitle(if (existing == null) "New reminder" else "Edit reminder")
            .setView(fields, dp(20), dp(8), dp(20), 0)
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val text = title.text.toString().trim()
                if (text.isEmpty()) {
                    Toast.makeText(this, "A reminder needs a title.", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                if (text.length > ReminderLogic.MAX_TEXT) {
                    Toast.makeText(
                        this,
                        "Keep the reminder under ${ReminderLogic.MAX_TEXT} characters.",
                        Toast.LENGTH_SHORT,
                    ).show()
                    return@setOnClickListener
                }
                val noteText = note.text.toString().trim()
                if (noteText.length > ReminderLogic.MAX_NOTE) {
                    Toast.makeText(
                        this,
                        "Keep the note under ${ReminderLogic.MAX_NOTE} characters.",
                        Toast.LENGTH_SHORT,
                    ).show()
                    return@setOnClickListener
                }
                val repeatDays = days.distinct().filter { it in 1..7 }.sorted()
                val savedAt = System.currentTimeMillis()
                var candidate = Reminder(
                    id = existing?.id ?: reminderStore.nextId(),
                    kind = existing?.kind ?: ReminderLogic.KIND_TASK,
                    triggerAt = selected.timeInMillis,
                    label = text,
                    note = noteText,
                    days = repeatDays,
                    hour = if (repeatDays.isEmpty()) -1 else selected.get(Calendar.HOUR_OF_DAY),
                    minute = if (repeatDays.isEmpty()) -1 else selected.get(Calendar.MINUTE),
                    createdAt = existing?.createdAt ?: savedAt,
                )
                if (repeatDays.isNotEmpty()) {
                    val next = ReminderLogic.nextOccurrence(candidate, savedAt, zone)
                    if (next != null) candidate = candidate.copy(triggerAt = next)
                }
                candidate = candidate.copy(done = false, completedAt = 0L, lastFiredAt = 0L)

                dialog.dismiss()
                if (existing == null) {
                    reminderStore.add(candidate)
                } else {
                    reminderScheduler.cancel(existing.id)
                    reminderStore.update(candidate)
                }
                armReminder(candidate)
                renderKnowledge()
            }
        }
        dialog.setOnDismissListener {
            title.clearFocus()
            note.clearFocus()
        }
        dialog.show()
        judeSkin.applyDialog(dialog)
        title.requestFocus()
    }

    /** Arms a reminder at its next valid time, or cancels it when nothing should fire. */
    private fun armReminder(reminder: Reminder) {
        if (reminder.done) {
            reminderScheduler.cancel(reminder.id)
            return
        }
        val now = System.currentTimeMillis()
        val at = ReminderLogic.nextSchedule(reminder, now, ZoneId.systemDefault())
        if (at == null) {
            reminderScheduler.cancel(reminder.id)
            return
        }
        val effective = if (at == reminder.triggerAt) reminder else reminder.copy(triggerAt = at)
        if (effective != reminder) reminderStore.update(effective)
        reminderScheduler.schedule(effective)
    }

    private fun pickerRow(): TextView = TextView(this).apply {
        setTextColor(judePalette.textPrimary)
        textSize = 14f
        typeface = judeType.body
        background = judeSkin.input()
        setPadding(dp(14), dp(12), dp(14), dp(12))
        isClickable = true
        isFocusable = true
    }

    private fun dialogWithInput(
        title: String,
        message: String?,
        input: EditText,
        onSave: (String) -> Unit,
    ) {
        val builder = AlertDialog.Builder(this)
            .setTitle(title)
            .setView(input, dp(20), dp(8), dp(20), 0)
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
        if (message != null) builder.setMessage(message)
        val dialog = builder.create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val value = input.text.toString().trim()
                if (value.isEmpty()) {
                    Toast.makeText(this, "This can't be empty.", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                dialog.dismiss()
                onSave(value)
            }
        }
        dialog.setOnDismissListener { input.clearFocus() }
        dialog.show()
        judeSkin.applyDialog(dialog)
        input.requestFocus()
    }

    private fun inputField(initial: String, hintText: String, multiline: Boolean = false): EditText =
        EditText(this).apply {
            setText(initial)
            setSelection(initial.length)
            hint = hintText
            setTextColor(judePalette.textPrimary)
            setHintTextColor(judePalette.textMuted)
            typeface = judeType.body
            background = judeSkin.input()
            setPadding(dp(14), dp(10), dp(14), dp(10))
            if (multiline) {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                minLines = 3
                gravity = Gravity.TOP
            } else {
                setSingleLine()
            }
        }

    private fun confirmDestructive(title: String, message: String, onConfirm: () -> Unit) {
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton("Delete") { _, _ -> onConfirm() }
            .setNegativeButton("Cancel", null)
            .show()
            .also { judeSkin.applyDialog(it) }
    }

    /** Newest OpenCode title wins, unless the user renamed the conversation on this phone. */
    private fun refreshTitles() {
        if (!BackendConfig(this).isConfigured) return
        backend.sessionTitles { titles ->
            runOnUiThread {
                if (isFinishing || isDestroyed || titles.isEmpty()) return@runOnUiThread
                var changed = false
                for ((id, title) in titles) {
                    if (ConversationMetaStore.titleOverride(this, id) != null) continue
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
            title = getString(R.string.conversations_new),
            subtitle = getString(R.string.conversations_new_subtitle),
            accent = true,
            active = false,
            pinned = false,
            onClick = {
                startNewConversation()
                finish()
            },
        )

        addDivider()
        addSection(
            getString(
                if (query.isBlank()) R.string.section_recent else R.string.section_results,
            ),
        )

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
                    ConversationStore.pruneEmpty(this, entry.conversation.id)
                    finish()
                },
                onLongClick = { showActions(entry, active = entry.conversation.id == activeId) },
            )
            if (index < visible.lastIndex) addDivider()
        }
    }

    /**
     * The list's "New conversation" opens a fresh thread unless the active one is still untouched
     * (the only time the list can show one): then the user is already in the new conversation and
     * a second stub would be pure noise. A draft counts as touched, so a new thread still opens.
     */
    private fun startNewConversation() {
        val current = ConversationStore.active(this)
        val hasDraft = ConversationDrafts.hasDraft(this, current.id)
        if (ConversationStore.isUntouchedEmpty(current, hasDraft)) return
        ConversationStore.create(this)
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
            setPadding(0, dimen(R.dimen.space_13), 0, dimen(R.dimen.space_13))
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
                    layoutParams = LinearLayout.LayoutParams(
                        dimen(R.dimen.space_6),
                        dimen(R.dimen.space_6),
                    ).apply {
                        marginStart = dimen(R.dimen.space_10)
                    }
                },
            )
            titleRow.addView(
                TextView(this).apply {
                    text = getString(R.string.conversations_active)
                    setTextColor(judePalette.link)
                    textSize = 11f
                    letterSpacing = 0.08f
                    setPadding(dimen(R.dimen.space_6), 0, 0, 0)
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
                setPadding(
                    0,
                    dimen(R.dimen.space_2),
                    dimen(R.dimen.space_12),
                    0,
                )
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
                    dimen(R.dimen.space_1),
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
                setPadding(0, dimen(R.dimen.space_24), 0, dimen(R.dimen.space_2))
            },
        )
    }

    // ------------------------------------------------------------- contents

    private fun summary(conversation: Conversation): String {
        val count = conversation.messages.count { it.chip == null }
        val turns = if (count == 0) {
            emptyTurnsLabel(conversation.id)
        } else {
            resources.getQuantityString(R.plurals.conversation_message_count, count, count)
        }
        return getString(
            R.string.conversations_row_summary,
            turns,
            timestamp(conversation.updatedAt),
        )
    }

    /** A message-less thread shows its saved composer draft instead of a bare "No messages". */
    private fun emptyTurnsLabel(conversationId: String): String {
        val draft = ConversationDrafts.draft(this, conversationId)
            ?: return getString(R.string.conversation_no_messages)
        return getString(R.string.conversation_draft_preview, ConversationDrafts.preview(draft))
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
            .setTitle(R.string.conversation_delete_title)
            .setMessage(getString(R.string.conversation_delete_message, conversation.title))
            .setPositiveButton(R.string.conversation_delete_confirm) { _, _ ->
                ConversationStore.delete(this, conversation.id)
                render()
            }
            .setNegativeButton(R.string.confirmation_cancel, null)
            .show()
            .also { judeSkin.applyDialog(it) }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun dimen(id: Int): Int = resources.getDimensionPixelSize(id)

    companion object {
        private const val SWIPE_FRACTION = 0.22f
        private const val SWIPE_MS = 700L
    }
}

private enum class Tab { CHATS, KNOWLEDGE }
