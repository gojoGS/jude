package dev.jude.assistant.ui.automations

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.jude.assistant.automation.Automation
import dev.jude.assistant.automation.AutomationAction
import dev.jude.assistant.automation.AutomationText
import dev.jude.assistant.automation.AutomationTrigger
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Keeps the list, the capability warnings, and the whole editor form across a rotation. */
@HiltViewModel
internal class AutomationsViewModel @Inject constructor(
    private val gateway: AutomationsGateway,
) : ViewModel() {

    private val _state = MutableStateFlow(AutomationsUiState())
    val state: StateFlow<AutomationsUiState> = _state.asStateFlow()

    init {
        refresh()
    }

    /** Runs on every entry, including a return from system Settings after a grant changed. */
    fun onResume() {
        refresh()
        gateway.armStale { viewModelScope.launch { refresh() } }
    }

    fun openEditor(id: Long?) {
        val record = id?.let { target -> gateway.load().firstOrNull { it.id == target } }
        _state.value = _state.value.copy(editor = AutomationDraft.from(record), notice = null)
    }

    fun updateDraft(transform: (AutomationDraft) -> AutomationDraft) {
        val draft = _state.value.editor ?: return
        _state.value = _state.value.copy(editor = transform(draft).copy(error = null))
    }

    fun closeEditor() {
        _state.value = _state.value.copy(editor = null, notice = null)
    }

    fun save() {
        val draft = _state.value.editor ?: return
        val now = System.currentTimeMillis()
        when (val result = draft.toRecord(gateway.nextId(), now, ZoneId.systemDefault())) {
            is AutomationDraftResult.Invalid -> {
                _state.value = _state.value.copy(editor = draft.copy(error = result.error))
            }

            is AutomationDraftResult.Valid -> saveRecord(draft, result.automation)
        }
    }

    fun delete() {
        val id = _state.value.editor?.existing?.id ?: return
        gateway.delete(id)
        _state.value = _state.value.copy(editor = null, notice = null)
        refresh()
    }

    fun toggleEnabled(id: Long, enabled: Boolean) {
        gateway.setEnabled(id, enabled)
        refresh()
    }

    fun runNow() {
        val id = _state.value.editor?.existing?.id ?: return
        val message = gateway.runNow(id)
        _state.value = _state.value.copy(notice = AutomationsNotice.Message(message))
        refresh()
    }

    fun dismissNotice() {
        _state.value = _state.value.copy(notice = null)
    }

    fun notificationPermissionShown() {
        _state.value = _state.value.copy(requestNotificationPermission = false)
    }

    private fun saveRecord(draft: AutomationDraft, record: Automation) {
        val first = draft.existing == null
        if (first && !gateway.add(record)) {
            _state.value = _state.value.copy(notice = AutomationsNotice.LimitReached)
            return
        }
        if (!first) gateway.update(record)
        gateway.applyScheduling(record)
        val permission = first &&
            needsNotification(record) &&
            !_state.value.capabilities.postNotificationsGranted
        _state.value = _state.value.copy(
            editor = null,
            notice = null,
            requestNotificationPermission = permission,
        )
        refresh()
    }

    private fun refresh() {
        val capabilities = gateway.capabilities()
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        val records = gateway.load()
        _state.value = _state.value.copy(
            rows = records.map { row(it, now, zone) },
            warnings = warnings(capabilities, records),
            capabilities = capabilities,
        )
    }

    private fun row(automation: Automation, now: Long, zone: ZoneId): AutomationRow =
        AutomationRow(
            id = automation.id,
            title = automation.title,
            summary = AutomationText.summary(automation, now, zone),
            lastRun = AutomationText.lastRun(automation, now, zone),
            enabled = automation.enabled,
        )

    private fun warnings(
        capabilities: AutomationsCapabilities,
        records: List<Automation>,
    ): List<AutomationWarning> = buildList {
        if (!capabilities.notificationsEnabled) add(AutomationWarning.NOTIFICATIONS_OFF)
        if (!capabilities.exactAlarmsAllowed) add(AutomationWarning.EXACT_ALARMS_OFF)
        if (!capabilities.notificationAccess &&
            records.any { it.trigger is AutomationTrigger.NotificationMatch }
        ) {
            add(AutomationWarning.NOTIFICATION_ACCESS_OFF)
        }
        if (!capabilities.calendarGranted &&
            records.any { it.trigger is AutomationTrigger.CalendarEvent }
        ) {
            add(AutomationWarning.CALENDAR_ACCESS_OFF)
        }
        if (!capabilities.geofenceGranted &&
            records.any { it.trigger is AutomationTrigger.Geofence }
        ) {
            add(AutomationWarning.LOCATION_ACCESS_OFF)
        }
    }

    private fun needsNotification(automation: Automation): Boolean =
        automation.action is AutomationAction.Notify || automation.action is AutomationAction.Prompt
}
