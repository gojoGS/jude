package dev.jude.assistant.ui.briefings

/** How the last firing ended, without the stored string ids leaking into the screen. */
enum class BriefingRunOutcome { DELIVERED, FAILED, SKIPPED }

data class BriefingRunView(
    val outcome: BriefingRunOutcome,
    val at: Long,
    val detail: String,
)

/** One row of the scheduled list; the screen turns these values into copy. */
data class BriefingRow(
    val id: Long,
    val name: String,
    val timeLabel: String,
    val daysLabel: String,
    val enabled: Boolean,
    val interrupt: Boolean,
    val lastRun: BriefingRunView?,
)

enum class BriefingEditorError {
    NAME_REQUIRED,
    PROMPT_REQUIRED,
    DAYS_REQUIRED,
    TIME_INVALID,
}

/**
 * The add/edit form. It lives in [BriefingsUiState] rather than the dialog, so a rotation keeps
 * every typed value and a half-finished day selection.
 */
data class BriefingEditor(
    val id: Long? = null,
    val name: String = "",
    val prompt: String = "",
    val hour: Int = 7,
    val minute: Int = 0,
    val days: Set<Int> = setOf(1, 2, 3, 4, 5),
    val speak: Boolean = false,
    val interrupt: Boolean = false,
    val enabled: Boolean = true,
    val error: BriefingEditorError? = null,
    val daysDraft: Set<Int>? = null,
)

data class BriefingsUiState(
    val enabled: Boolean = false,
    val quietStartMinutes: Int = 22 * 60,
    val quietEndMinutes: Int = 7 * 60,
    val notificationsEnabled: Boolean = true,
    val exactAlarmsAllowed: Boolean = true,
    val briefings: List<BriefingRow> = emptyList(),
    val editor: BriefingEditor? = null,
    val pendingDelete: BriefingRow? = null,
    /** Set once after the first briefing is saved; the route launches the permission request. */
    val pendingNotificationPermission: Boolean = false,
)

/**
 * Everything the stateless screen can ask for. The ViewModel implements the data actions and the
 * route overrides the three platform pickers; test screens use the no-op defaults.
 */
interface BriefingsCallbacks {
    fun setMasterEnabled(enabled: Boolean) = Unit

    fun pickQuietStart() = Unit

    fun pickQuietEnd() = Unit

    fun addBriefing() = Unit

    fun editBriefing(id: Long) = Unit

    fun closeEditor() = Unit

    fun setEditorName(name: String) = Unit

    fun setEditorPrompt(prompt: String) = Unit

    fun pickEditorTime() = Unit

    fun openDaysPicker() = Unit

    fun toggleEditorDay(day: Int) = Unit

    fun confirmDays() = Unit

    fun cancelDays() = Unit

    fun setEditorSpeak(speak: Boolean) = Unit

    fun setEditorInterrupt(interrupt: Boolean) = Unit

    fun setEditorEnabled(enabled: Boolean) = Unit

    fun saveEditor() = Unit

    fun requestDelete(id: Long) = Unit

    fun confirmDelete() = Unit

    fun cancelDelete() = Unit
}
