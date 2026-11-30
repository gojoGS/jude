package dev.jude.assistant.ui.conversations

import android.content.Context
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.jude.assistant.R
import dev.jude.assistant.reminders.Reminder
import dev.jude.assistant.reminders.ReminderLogic
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** A new reminder starts an hour out, rounded up to the next five-minute mark. */
private const val NEW_REMINDER_LEAD_MS = 60L * 60L * 1_000L
private const val MINUTE_STEP = 5
private const val NOTE_PREVIEW_LENGTH = 90

/**
 * The local half of the Knowledge tab: reminders, tasks, and running timers.
 *
 * The store is small and synchronous, so rows are rebuilt in place after every write. Scheduling
 * follows the activity's rules exactly: every save and every un-done cancel-then-arms through
 * [RemindersGateway], and a reminder with nothing left to fire has its alarm cancelled instead.
 */
@HiltViewModel
internal class RemindersViewModel @Inject constructor(
    private val gateway: RemindersGateway,
    @ApplicationContext private val context: Context,
) : ViewModel() {

    private val _state = MutableStateFlow(RemindersUiState())
    val state: StateFlow<RemindersUiState> = _state.asStateFlow()

    private val timeFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault())

    /** The local lists do not depend on the backend, so this is a plain re-read. */
    fun refresh() {
        reload()
    }

    // ------------------------------------------------------------------ editor

    fun add() {
        val editor = newEditor(now = gateway.now(), zone = gateway.zone())
        _state.update { it.copy(editor = editor, delete = null) }
    }

    fun edit(row: ReminderRow) {
        val reminder = gateway.all().firstOrNull { it.id == row.id } ?: return
        val zone = gateway.zone()
        val at = Instant.ofEpochMilli(reminder.triggerAt).atZone(zone)
        val editor = ReminderEditor(
            id = reminder.id,
            kind = reminder.kind,
            title = reminder.label,
            note = reminder.note,
            year = at.year,
            month = at.monthValue,
            day = at.dayOfMonth,
            hour = at.hour,
            minute = at.minute,
            second = at.second,
            nano = at.nano,
            days = reminder.days,
            repeatDraft = reminder.days.toSet(),
            createdAt = reminder.createdAt,
        )
        _state.update { it.copy(editor = editor, delete = null) }
    }

    fun changeTitle(value: String) {
        updateEditor { it.copy(title = value, problem = null) }
    }

    fun changeNote(value: String) {
        updateEditor { it.copy(note = value, problem = null) }
    }

    fun openPicker(picker: ReminderPicker) {
        updateEditor {
            it.copy(
                picker = picker,
                repeatDraft = if (picker == ReminderPicker.Repeat) it.days.toSet() else it.repeatDraft,
            )
        }
    }

    fun closePicker() {
        updateEditor { it.copy(picker = null) }
    }

    fun setDate(year: Int, month: Int, day: Int) {
        updateEditor {
            it.copy(year = year, month = month, day = day, picker = null, problem = null)
        }
    }

    fun setTime(hour: Int, minute: Int) {
        updateEditor { it.copy(hour = hour, minute = minute, picker = null, problem = null) }
    }

    fun setRepeatDay(day: Int, checked: Boolean) {
        updateEditor { editor ->
            val draft = if (checked) editor.repeatDraft + day else editor.repeatDraft - day
            editor.copy(repeatDraft = draft)
        }
    }

    fun confirmRepeat() {
        updateEditor {
            it.copy(
                days = it.repeatDraft.filter { day -> day in 1..7 }.sorted(),
                picker = null,
            )
        }
    }

    fun dismissEditor() {
        _state.update { it.copy(editor = null) }
    }

    fun save() {
        val editor = _state.value.editor ?: return
        val title = editor.title.trim()
        when {
            title.isEmpty() -> problem(ReminderProblem.TitleMissing)
            title.length > ReminderLogic.MAX_TEXT -> problem(ReminderProblem.TitleTooLong)
            editor.note.trim().length > ReminderLogic.MAX_NOTE -> problem(ReminderProblem.NoteTooLong)
            else -> saveValid(editor, title)
        }
    }

    // ------------------------------------------------------------------ actions

    fun toggle(row: ReminderRow, done: Boolean) {
        val reminder = gateway.all().firstOrNull { it.id == row.id } ?: return
        val now = gateway.now()
        val updated = ReminderLogic.markDone(reminder, done, now)
        gateway.cancel(reminder.id)
        gateway.update(updated)
        if (!done) arm(updated, now, gateway.zone())
        reload()
    }

    fun requestDelete(row: ReminderRow) {
        val reminder = gateway.all().firstOrNull { it.id == row.id } ?: return
        _state.update { it.copy(delete = ReminderDeleteTarget(reminder.id, reminder.label)) }
    }

    fun confirmDelete() {
        val target = _state.value.delete ?: return
        gateway.cancel(target.id)
        gateway.remove(target.id)
        _state.update { it.copy(delete = null) }
        reload()
    }

    fun dismissDelete() {
        _state.update { it.copy(delete = null) }
    }

    fun cancelTimer(timer: TimerRow) {
        gateway.cancel(timer.id)
        gateway.remove(timer.id)
        reload()
    }

    // -------------------------------------------------------------------- save

    private fun saveValid(editor: ReminderEditor, title: String) {
        val now = gateway.now()
        val zone = gateway.zone()
        val repeatDays = editor.days.distinct().filter { day -> day in 1..7 }.sorted()
        var candidate = Reminder(
            id = editor.id ?: gateway.nextId(),
            kind = editor.kind,
            triggerAt = triggerAt(editor, zone),
            label = title,
            note = editor.note.trim(),
            days = repeatDays,
            hour = if (repeatDays.isEmpty()) -1 else editor.hour,
            minute = if (repeatDays.isEmpty()) -1 else editor.minute,
            createdAt = if (editor.id == null) now else editor.createdAt,
        )
        if (repeatDays.isNotEmpty()) {
            val next = ReminderLogic.nextOccurrence(candidate, now, zone)
            if (next != null) candidate = candidate.copy(triggerAt = next)
        }
        candidate = candidate.copy(done = false, completedAt = 0L, lastFiredAt = 0L)

        if (editor.id == null) {
            gateway.add(candidate)
        } else {
            gateway.cancel(editor.id)
            gateway.update(candidate)
        }
        arm(candidate, now, zone)
        _state.update { it.copy(editor = null) }
        reload()
    }

    private fun triggerAt(editor: ReminderEditor, zone: ZoneId): Long =
        ZonedDateTime.of(
            editor.year,
            editor.month,
            editor.day,
            editor.hour,
            editor.minute,
            editor.second,
            editor.nano,
            zone,
        ).toInstant().toEpochMilli()

    /** Arms at the next valid time, or cancels when nothing should fire. */
    private fun arm(reminder: Reminder, now: Long, zone: ZoneId) {
        if (reminder.done) {
            gateway.cancel(reminder.id)
            return
        }
        val at = ReminderLogic.nextSchedule(reminder, now, zone)
        if (at == null) {
            gateway.cancel(reminder.id)
            return
        }
        val effective = if (at == reminder.triggerAt) reminder else reminder.copy(triggerAt = at)
        if (effective != reminder) gateway.update(effective)
        gateway.schedule(effective)
    }

    private fun problem(problem: ReminderProblem) {
        updateEditor { it.copy(problem = problem) }
    }

    private fun updateEditor(block: (ReminderEditor) -> ReminderEditor) {
        _state.update { state ->
            val editor = state.editor ?: return@update state
            state.copy(editor = block(editor))
        }
    }

    // -------------------------------------------------------------------- rows

    private fun reload() {
        val now = gateway.now()
        val zone = gateway.zone()
        val all = gateway.all()
        val items = all.filter { it.kind != ReminderLogic.KIND_TIMER }
        val grouped = ReminderLogic.group(items, now, zone)
        val rows = listOf(
            ReminderBucket.Today to grouped.today,
            ReminderBucket.Upcoming to grouped.upcoming,
            ReminderBucket.Overdue to grouped.overdue,
            ReminderBucket.Done to grouped.done,
        ).flatMap { (bucket, reminders) ->
            reminders.map { reminder -> reminderRow(reminder, bucket, now, zone) }
        }
        val timers = all
            .filter {
                it.kind == ReminderLogic.KIND_TIMER && !it.done && it.triggerAt > now
            }
            .map { timerRow(it, zone) }
        _state.update {
            it.copy(
                rows = rows,
                timers = timers,
                total = items.size,
                open = grouped.today.size + grouped.upcoming.size + grouped.overdue.size,
            )
        }
    }

    private fun reminderRow(
        reminder: Reminder,
        bucket: ReminderBucket,
        now: Long,
        zone: ZoneId,
    ): ReminderRow {
        val parts = buildList {
            kindLabel(reminder.kind).takeIf { it.isNotEmpty() }?.let(::add)
            add(ReminderLogic.dueDescription(reminder, now, zone))
            notePreview(reminder.note).takeIf { it.isNotEmpty() }?.let(::add)
        }
        return ReminderRow(
            id = reminder.id,
            title = reminderTitle(reminder),
            subtitle = parts.joinToString(context.getString(R.string.knowledge_summary_separator)),
            done = reminder.done,
            bucket = bucket,
        )
    }

    private fun timerRow(reminder: Reminder, zone: ZoneId): TimerRow {
        val label = reminder.label.trim()
        val whenText = Instant.ofEpochMilli(reminder.triggerAt).atZone(zone).format(timeFormat)
        val title = label.ifEmpty { context.getString(R.string.card_timer) }
        val subtitle = if (label.isEmpty()) {
            whenText
        } else {
            context.getString(R.string.reminder_timer_subtitle, whenText)
        }
        return TimerRow(id = reminder.id, title = title, subtitle = subtitle)
    }

    private fun reminderTitle(reminder: Reminder): String = reminder.label.trim().ifEmpty {
        if (reminder.kind == ReminderLogic.KIND_ALARM) {
            context.getString(R.string.card_alarm)
        } else {
            context.getString(R.string.reminder_kind_reminder)
        }
    }

    private fun kindLabel(kind: String): String = when (kind) {
        ReminderLogic.KIND_ALARM -> context.getString(R.string.card_alarm)
        ReminderLogic.KIND_TASK -> context.getString(R.string.reminder_kind_task)
        else -> ""
    }

    private fun notePreview(note: String): String {
        val flat = note.trim().replace('\n', ' ')
        if (flat.isEmpty()) return ""
        if (flat.length <= NOTE_PREVIEW_LENGTH) return flat
        return flat.take(NOTE_PREVIEW_LENGTH - 1).trimEnd() + "…"
    }

    private fun newEditor(now: Long, zone: ZoneId): ReminderEditor {
        val base = Instant.ofEpochMilli(now + NEW_REMINDER_LEAD_MS)
            .atZone(zone)
            .withSecond(0)
            .withNano(0)
        val offset = (MINUTE_STEP - base.minute % MINUTE_STEP) % MINUTE_STEP
        val start = base.plusMinutes(offset.toLong())
        return ReminderEditor(
            kind = ReminderLogic.KIND_TASK,
            year = start.year,
            month = start.monthValue,
            day = start.dayOfMonth,
            hour = start.hour,
            minute = start.minute,
        )
    }
}
