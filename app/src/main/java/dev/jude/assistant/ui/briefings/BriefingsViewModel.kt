package dev.jude.assistant.ui.briefings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.jude.assistant.briefing.Briefing
import dev.jude.assistant.briefing.BriefingPolicy
import dev.jude.assistant.briefing.BriefingRun
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

@HiltViewModel
class BriefingsViewModel @Inject constructor(
    private val repository: BriefingRepository,
    private val alarms: BriefingAlarms,
    private val capabilities: BriefingCapabilities,
) : ViewModel(), BriefingsCallbacks {

    private val mutableState = MutableStateFlow(read())

    val state: StateFlow<BriefingsUiState> = mutableState.asStateFlow()

    /** A run can finish while the screen is open, so the route refreshes on every resume. */
    fun refresh() {
        val current = mutableState.value
        mutableState.value = read().copy(
            editor = current.editor,
            pendingDelete = current.pendingDelete,
            pendingNotificationPermission = current.pendingNotificationPermission,
        )
    }

    override fun setMasterEnabled(enabled: Boolean) {
        repository.setEnabled(enabled)
        if (enabled) alarms.rescheduleAll() else alarms.cancelAll()
        mutableState.value = read().copy(editor = mutableState.value.editor)
    }

    fun setQuietStart(minutes: Int) {
        repository.setQuietHours(minutes, repository.quietEndMinutes())
        mutableState.value = read().copy(editor = mutableState.value.editor)
    }

    fun setQuietEnd(minutes: Int) {
        repository.setQuietHours(repository.quietStartMinutes(), minutes)
        mutableState.value = read().copy(editor = mutableState.value.editor)
    }

    // ------------------------------------------------------------------ editor

    override fun addBriefing() {
        mutableState.value = mutableState.value.copy(editor = BriefingEditor())
    }

    override fun editBriefing(id: Long) {
        val briefing = repository.get(id) ?: return
        mutableState.value = mutableState.value.copy(
            editor = BriefingEditor(
                id = briefing.id,
                name = briefing.name,
                prompt = briefing.prompt,
                hour = briefing.hour,
                minute = briefing.minute,
                days = briefing.days.toSet(),
                speak = briefing.speak,
                interrupt = briefing.interrupt,
                enabled = briefing.enabled,
            ),
        )
    }

    override fun closeEditor() {
        mutableState.value = mutableState.value.copy(editor = null)
    }

    override fun setEditorName(name: String) = updateEditor { it.copy(name = name, error = null) }

    override fun setEditorPrompt(prompt: String) =
        updateEditor { it.copy(prompt = prompt, error = null) }

    fun setEditorTime(hour: Int, minute: Int) =
        updateEditor { it.copy(hour = hour, minute = minute, error = null) }

    override fun openDaysPicker() = updateEditor { it.copy(daysDraft = it.days) }

    override fun toggleEditorDay(day: Int) {
        if (day !in 1..7) return
        updateEditor { editor ->
            val draft = editor.daysDraft ?: editor.days
            editor.copy(daysDraft = if (day in draft) draft - day else draft + day)
        }
    }

    override fun confirmDays() {
        val editor = mutableState.value.editor ?: return
        val draft = editor.daysDraft ?: return
        if (draft.isEmpty()) return
        mutableState.value = mutableState.value.copy(
            editor = editor.copy(days = draft.toSortedSet(), daysDraft = null, error = null),
        )
    }

    override fun cancelDays() = updateEditor { it.copy(daysDraft = null) }

    override fun setEditorSpeak(speak: Boolean) = updateEditor { it.copy(speak = speak) }

    override fun setEditorInterrupt(interrupt: Boolean) =
        updateEditor { it.copy(interrupt = interrupt) }

    override fun setEditorEnabled(enabled: Boolean) = updateEditor { it.copy(enabled = enabled) }

    override fun saveEditor() {
        val editor = mutableState.value.editor ?: return
        val name = editor.name.trim()
        val prompt = editor.prompt.trim()
        val error = validationError(editor, name, prompt)
        if (error != null) {
            mutableState.value = mutableState.value.copy(editor = editor.copy(error = error))
            return
        }
        val existing = editor.id?.let(repository::get)
        val firstBriefing = repository.all().isEmpty()
        val briefing = Briefing(
            id = existing?.id ?: repository.nextId(),
            name = name.take(MAX_NAME),
            prompt = prompt.take(MAX_PROMPT),
            hour = editor.hour,
            minute = editor.minute,
            days = editor.days.sorted(),
            enabled = editor.enabled,
            speak = editor.speak,
            interrupt = editor.interrupt,
            createdAt = existing?.createdAt ?: System.currentTimeMillis(),
        )
        if (existing == null) repository.add(briefing) else repository.update(briefing)
        if (firstBriefing) repository.setEnabled(true)
        if (existing != null && existing.name != briefing.name) {
            viewModelScope.launch {
                repository.renamePinnedConversation(briefing.id, existing.name, briefing.name)
            }
        }
        if (briefing.enabled && repository.enabled()) {
            alarms.scheduleNext(briefing)
        } else {
            alarms.cancel(briefing.id)
        }
        val askPermission = firstBriefing && !capabilities.notificationsPermissionGranted()
        mutableState.value = read().copy(pendingNotificationPermission = askPermission)
    }

    // ----------------------------------------------------------------- deletion

    override fun requestDelete(id: Long) {
        val row = mutableState.value.briefings.firstOrNull { it.id == id } ?: return
        mutableState.value = mutableState.value.copy(editor = null, pendingDelete = row)
    }

    override fun confirmDelete() {
        val row = mutableState.value.pendingDelete ?: return
        alarms.cancel(row.id)
        repository.remove(row.id)
        mutableState.value = read().copy(editor = mutableState.value.editor)
    }

    override fun cancelDelete() {
        mutableState.value = mutableState.value.copy(pendingDelete = null)
    }

    /** Clears the one-shot flag before the route launches the system permission request. */
    fun onNotificationPermissionRequested() {
        mutableState.value = mutableState.value.copy(pendingNotificationPermission = false)
    }

    fun onNotificationPermissionResult() = refresh()

    // ------------------------------------------------------------------- state

    private fun read(): BriefingsUiState = BriefingsUiState(
        enabled = repository.enabled(),
        quietStartMinutes = repository.quietStartMinutes(),
        quietEndMinutes = repository.quietEndMinutes(),
        notificationsEnabled = capabilities.notificationsEnabled(),
        exactAlarmsAllowed = capabilities.exactAlarmsAllowed(),
        briefings = repository.all().map(::row),
    )

    private fun row(briefing: Briefing): BriefingRow = BriefingRow(
        id = briefing.id,
        name = briefing.name,
        timeLabel = BriefingPolicy.timeLabel(briefing.hour, briefing.minute),
        daysLabel = BriefingPolicy.daysLabel(briefing.days.toSet()),
        enabled = briefing.enabled,
        interrupt = briefing.interrupt,
        lastRun = repository.run(briefing.id)?.let(::runView),
    )

    private fun runView(run: BriefingRun): BriefingRunView {
        val outcome = when (run.outcome) {
            BriefingRun.DELIVERED -> BriefingRunOutcome.DELIVERED
            BriefingRun.FAILED -> BriefingRunOutcome.FAILED
            else -> BriefingRunOutcome.SKIPPED
        }
        val detail = if (outcome == BriefingRunOutcome.DELIVERED) {
            ""
        } else {
            run.detail.take(MAX_DETAIL)
        }
        return BriefingRunView(outcome = outcome, at = run.at, detail = detail)
    }

    private fun validationError(
        editor: BriefingEditor,
        name: String,
        prompt: String,
    ): BriefingEditorError? = when {
        name.isEmpty() -> BriefingEditorError.NAME_REQUIRED
        prompt.isEmpty() -> BriefingEditorError.PROMPT_REQUIRED
        editor.days.isEmpty() -> BriefingEditorError.DAYS_REQUIRED
        editor.hour !in 0..23 || editor.minute !in 0..59 -> BriefingEditorError.TIME_INVALID
        else -> null
    }

    private fun updateEditor(block: (BriefingEditor) -> BriefingEditor) {
        val editor = mutableState.value.editor ?: return
        mutableState.value = mutableState.value.copy(editor = block(editor))
    }

    private companion object {
        const val MAX_NAME = 80
        const val MAX_PROMPT = 4000
        const val MAX_DETAIL = 60
    }
}
