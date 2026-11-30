package dev.jude.assistant.ui.rules

import dev.jude.assistant.automation.NotificationRuleMode

/** Limits the legacy editor enforced, shared by the ViewModel and the stateless editor. */
internal const val MAX_RULE_SENDER = 80
internal const val MAX_RULE_NOTE = 200

/** One rule as the list shows it; the screen supplies the localized mode and sender copy. */
data class NotificationRuleRow(
    val index: Int,
    val label: String,
    val packageName: String,
    val mode: NotificationRuleMode,
    val senderFilter: String,
    val note: String,
)

enum class RuleEditorError {
    PACKAGE_REQUIRED,
    SENDER_TOO_LONG,
    NOTE_TOO_LONG,
    CAP_REACHED,
    SAVE_FAILED,
}

/** The add/edit form, kept in the ViewModel so a rotation keeps typed sender, note, and mode. */
data class RuleEditor(
    val index: Int? = null,
    val packageName: String = "",
    val label: String = "",
    val mode: NotificationRuleMode = NotificationRuleMode.ALLOW,
    val sender: String = "",
    val note: String = "",
    val modePickerOpen: Boolean = false,
    val error: RuleEditorError? = null,
)

/** The app picker's loaded result; it stays here across a rotation instead of being re-queried. */
data class RuleAppPicker(
    val choices: List<RuleAppChoice> = emptyList(),
    val manual: Boolean = false,
    val packageInput: String = "",
)

enum class NotificationRuleNotice { SAVED, DELETED }

data class NotificationRulesUiState(
    val rules: List<NotificationRuleRow> = emptyList(),
    val quietStartMinutes: Int = 22 * 60,
    val quietEndMinutes: Int = 7 * 60,
    val notificationAccess: Boolean = false,
    val editor: RuleEditor? = null,
    val picker: RuleAppPicker? = null,
    val pendingDelete: NotificationRuleRow? = null,
    val notice: NotificationRuleNotice? = null,
)

/** The stateless screen's actions; [openBriefings] is overridden by the route for navigation. */
interface NotificationRulesCallbacks {
    fun addRule() = Unit

    fun editRule(index: Int) = Unit

    fun closeEditor() = Unit

    fun setEditorMode(mode: NotificationRuleMode) = Unit

    fun openModePicker() = Unit

    fun closeModePicker() = Unit

    fun setEditorSender(sender: String) = Unit

    fun setEditorNote(note: String) = Unit

    fun saveEditor() = Unit

    fun requestDelete(index: Int) = Unit

    fun confirmDelete() = Unit

    fun cancelDelete() = Unit

    fun chooseApp(packageName: String) = Unit

    fun openPackagePrompt() = Unit

    fun setPackageInput(input: String) = Unit

    fun submitPackage() = Unit

    fun cancelPicker() = Unit

    fun openBriefings() = Unit

    fun consumeNotice() = Unit
}
