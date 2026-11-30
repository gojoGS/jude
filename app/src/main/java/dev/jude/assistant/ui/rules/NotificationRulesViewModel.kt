package dev.jude.assistant.ui.rules

import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.jude.assistant.automation.NotificationRule
import dev.jude.assistant.automation.NotificationRuleMode
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

@HiltViewModel
class NotificationRulesViewModel @Inject constructor(
    private val store: NotificationRuleStore,
    private val apps: RuleAppSource,
    private val quietHours: RuleQuietHours,
    private val capabilities: RuleCapabilities,
) : ViewModel(), NotificationRulesCallbacks {

    private val mutableState = MutableStateFlow(read())

    val state: StateFlow<NotificationRulesUiState> = mutableState.asStateFlow()

    fun refresh() {
        val current = mutableState.value
        mutableState.value = read().copy(
            editor = current.editor,
            picker = current.picker,
            pendingDelete = current.pendingDelete,
            notice = current.notice,
        )
    }

    // --------------------------------------------------------------- app picker

    override fun addRule() {
        val existing = store.all().map { it.packageName }
        mutableState.value = mutableState.value.copy(
            picker = RuleAppPicker(choices = apps.choices(existing)),
        )
    }

    override fun chooseApp(packageName: String) {
        val clean = packageName.trim()
        if (clean.isEmpty()) return
        mutableState.value = mutableState.value.copy(
            picker = null,
            editor = RuleEditor(packageName = clean, label = apps.label(clean)),
        )
    }

    override fun openPackagePrompt() {
        val picker = mutableState.value.picker ?: RuleAppPicker()
        mutableState.value = mutableState.value.copy(picker = picker.copy(manual = true))
    }

    override fun setPackageInput(input: String) {
        val picker = mutableState.value.picker ?: return
        mutableState.value = mutableState.value.copy(picker = picker.copy(packageInput = input))
    }

    override fun submitPackage() {
        val picker = mutableState.value.picker ?: return
        chooseApp(picker.packageInput)
    }

    override fun cancelPicker() {
        mutableState.value = mutableState.value.copy(picker = null)
    }

    // ------------------------------------------------------------------ editor

    override fun editRule(index: Int) {
        val rule = store.all().getOrNull(index) ?: return
        mutableState.value = mutableState.value.copy(
            editor = RuleEditor(
                index = index,
                packageName = rule.packageName,
                label = apps.label(rule.packageName),
                mode = rule.mode,
                sender = rule.sender,
                note = rule.note,
            ),
        )
    }

    override fun closeEditor() {
        mutableState.value = mutableState.value.copy(editor = null)
    }

    override fun setEditorMode(mode: NotificationRuleMode) {
        updateEditor { it.copy(mode = mode, modePickerOpen = false, error = null) }
    }

    override fun openModePicker() = updateEditor { it.copy(modePickerOpen = true) }

    override fun closeModePicker() = updateEditor { it.copy(modePickerOpen = false) }

    override fun setEditorSender(sender: String) =
        updateEditor { it.copy(sender = sender, error = null) }

    override fun setEditorNote(note: String) = updateEditor { it.copy(note = note, error = null) }

    override fun saveEditor() {
        val editor = mutableState.value.editor ?: return
        val sender = editor.sender.trim()
        val note = editor.note.trim()
        val error = when {
            editor.packageName.isBlank() -> RuleEditorError.PACKAGE_REQUIRED
            sender.length > MAX_RULE_SENDER -> RuleEditorError.SENDER_TOO_LONG
            note.length > MAX_RULE_NOTE -> RuleEditorError.NOTE_TOO_LONG
            else -> null
        }
        if (error != null) {
            mutableState.value = mutableState.value.copy(editor = editor.copy(error = error))
            return
        }
        val rule = NotificationRule(
            packageName = editor.packageName,
            sender = sender,
            mode = editor.mode,
            note = note,
        )
        val saved = if (editor.index == null) {
            store.add(rule)
        } else {
            store.update(editor.index, rule)
        }
        if (!saved) {
            val failure = if (editor.index == null) {
                RuleEditorError.CAP_REACHED
            } else {
                RuleEditorError.SAVE_FAILED
            }
            mutableState.value = mutableState.value.copy(editor = editor.copy(error = failure))
            return
        }
        mutableState.value = read().copy(notice = NotificationRuleNotice.SAVED)
    }

    // ---------------------------------------------------------------- deletion

    override fun requestDelete(index: Int) {
        val row = mutableState.value.rules.firstOrNull { it.index == index } ?: return
        mutableState.value = mutableState.value.copy(editor = null, pendingDelete = row)
    }

    override fun confirmDelete() {
        val row = mutableState.value.pendingDelete ?: return
        store.remove(row.index)
        mutableState.value = read().copy(notice = NotificationRuleNotice.DELETED)
    }

    override fun cancelDelete() {
        mutableState.value = mutableState.value.copy(pendingDelete = null)
    }

    override fun consumeNotice() {
        mutableState.value = mutableState.value.copy(notice = null)
    }

    // ------------------------------------------------------------------- state

    private fun read(): NotificationRulesUiState = NotificationRulesUiState(
        rules = store.all().mapIndexed { index, rule ->
            NotificationRuleRow(
                index = index,
                label = apps.label(rule.packageName),
                packageName = rule.packageName,
                mode = rule.mode,
                senderFilter = rule.senderFilter,
                note = rule.note,
            )
        },
        quietStartMinutes = quietHours.startMinutes(),
        quietEndMinutes = quietHours.endMinutes(),
        notificationAccess = capabilities.notificationAccess(),
    )

    private fun updateEditor(block: (RuleEditor) -> RuleEditor) {
        val editor = mutableState.value.editor ?: return
        mutableState.value = mutableState.value.copy(editor = block(editor))
    }
}
