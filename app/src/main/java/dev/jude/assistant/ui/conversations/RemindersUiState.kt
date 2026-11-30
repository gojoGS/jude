package dev.jude.assistant.ui.conversations

import androidx.compose.runtime.Immutable

/** The group a reminder row sits in, in the order the knowledge tab shows them. */
internal enum class ReminderBucket { Today, Upcoming, Overdue, Done }

/** One reminder or task row, with its kind already folded into [subtitle]. */
@Immutable
internal data class ReminderRow(
    val id: Long,
    val title: String,
    val subtitle: String,
    val done: Boolean,
    val bucket: ReminderBucket,
)

/** One running timer row: no done state, only a countdown to its fire time. */
@Immutable
internal data class TimerRow(val id: Long, val title: String, val subtitle: String)

/** Which picker the reminder editor has open on top of itself. */
internal enum class ReminderPicker { Date, Time, Repeat }

/** The validation problem shown inside the editor; the screen maps it to copy. */
internal enum class ReminderProblem { TitleMissing, TitleTooLong, NoteTooLong }

/**
 * The reminder editor. The picked date, time, and repeat days live here, not in composition, so a
 * rotation (or any recomposition) keeps exactly what the user chose.
 */
@Immutable
internal data class ReminderEditor(
    val id: Long? = null,
    val kind: String,
    val title: String = "",
    val note: String = "",
    val year: Int,
    val month: Int,
    val day: Int,
    val hour: Int,
    val minute: Int,
    val second: Int = 0,
    val nano: Int = 0,
    val days: List<Int> = emptyList(),
    val repeatDraft: Set<Int> = emptySet(),
    val picker: ReminderPicker? = null,
    val problem: ReminderProblem? = null,
    val createdAt: Long = 0L,
)

/** The reminder or task whose delete confirmation is open. */
@Immutable
internal data class ReminderDeleteTarget(val id: Long, val title: String)

/**
 * The reminder and timer halves of the Knowledge tab.
 *
 * [rows] is already bucketed and ordered; [total] and [open] feed the section summary. The editor
 * is part of the state so it survives rotation like the rest of the screen.
 */
@Immutable
internal data class RemindersUiState(
    val rows: List<ReminderRow> = emptyList(),
    val timers: List<TimerRow> = emptyList(),
    val total: Int = 0,
    val open: Int = 0,
    val editor: ReminderEditor? = null,
    val delete: ReminderDeleteTarget? = null,
)
