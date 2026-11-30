package dev.jude.assistant.ui.automations

/** One automation as the list draws it; the summary wording lives in [dev.jude.assistant.automation.AutomationText]. */
internal data class AutomationRow(
    val id: Long,
    val title: String,
    val summary: String,
    val lastRun: String,
    val enabled: Boolean,
)

/**
 * A capability warning the list shows above the rows. The screen owns the copy, so the ViewModel
 * only reports which gates are closed.
 */
internal enum class AutomationWarning {
    NOTIFICATIONS_OFF,
    EXACT_ALARMS_OFF,
    NOTIFICATION_ACCESS_OFF,
    CALENDAR_ACCESS_OFF,
    LOCATION_ACCESS_OFF,
}

/** Why the editor could not save. Resource-backed kinds are worded by the screen. */
internal sealed interface AutomationEditorError {
    data object Title : AutomationEditorError
    data object Number : AutomationEditorError
    data object Latitude : AutomationEditorError
    data object Longitude : AutomationEditorError
    data object Radius : AutomationEditorError
    data class Validation(val message: String) : AutomationEditorError
}

/** One saved action's result, or the list cap, shown once and then dismissed. */
internal sealed interface AutomationsNotice {
    data object LimitReached : AutomationsNotice
    data class Message(val text: String) : AutomationsNotice
}

/** Everything the automations screen and its in-screen editor need to draw. */
internal data class AutomationsUiState(
    val rows: List<AutomationRow> = emptyList(),
    val warnings: List<AutomationWarning> = emptyList(),
    val capabilities: AutomationsCapabilities = AutomationsCapabilities(),
    val editor: AutomationDraft? = null,
    val notice: AutomationsNotice? = null,
    val requestNotificationPermission: Boolean = false,
)
