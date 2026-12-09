package dev.jude.assistant.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import dev.jude.assistant.R
import dev.jude.assistant.devices.BridgeState
import dev.jude.assistant.theme.JudeTheme as JudeThemeKind
import dev.jude.assistant.ui.components.ActionButton
import dev.jude.assistant.ui.components.ActionEmphasis
import dev.jude.assistant.ui.components.ActionRow
import dev.jude.assistant.ui.components.ActionRowKind
import dev.jude.assistant.ui.components.InfoRow
import dev.jude.assistant.ui.components.JudeScreen
import dev.jude.assistant.ui.components.Paragraph
import dev.jude.assistant.ui.components.SectionLabel
import dev.jude.assistant.ui.components.SwitchRow
import dev.jude.assistant.ui.theme.JudeTheme

@Suppress("LongParameterList")
@Composable
fun PermissionsScreen(
    state: PermissionsUiState,
    onBack: () -> Unit,
    onToggleActions: (Boolean) -> Unit,
    onToggleBackground: (Boolean) -> Unit,
    onStartBridge: () -> Unit,
    onToggleTool: (id: String, enabled: Boolean) -> Unit,
    onRequestNotifications: () -> Unit,
    onRequestDnd: () -> Unit,
    onRequestFullScreen: () -> Unit,
    onRequestContacts: () -> Unit,
    onRequestLocation: () -> Unit,
    onRequestCalendarRead: () -> Unit,
    onRequestCalendarWrite: () -> Unit,
    onRequestSms: () -> Unit,
    onBlockedApps: () -> Unit,
) {
    JudeScreen(title = stringResource(R.string.action_permissions_title), onBack = onBack) {
        SectionLabel(stringResource(R.string.section_control))
        SwitchRow(
            title = stringResource(R.string.actions_allow_title),
            subtitle = stringResource(R.string.actions_allow_subtitle),
            checked = state.actionsEnabled,
            onCheckedChange = onToggleActions,
        )
        SwitchRow(
            title = stringResource(R.string.actions_background_title),
            subtitle = stringResource(R.string.actions_background_subtitle),
            checked = state.backgroundEnabled,
            onCheckedChange = onToggleBackground,
        )
        if (state.bridgeStopped) {
            ActionButton(
                label = stringResource(R.string.bridge_start),
                onClick = onStartBridge,
                emphasis = ActionEmphasis.Primary,
            )
            Paragraph(stringResource(R.string.bridge_status_stopped_by_user))
        } else {
            InfoRow(
                title = stringResource(R.string.bridge_title),
                subtitle = bridgeSummary(state.bridge),
            )
        }

        SectionLabel(stringResource(R.string.section_access))
        ActionRow(
            title = stringResource(R.string.access_notifications_title),
            subtitle = accessSummary(
                granted = state.access.notifications,
                grantedText = stringResource(R.string.access_notifications_granted),
                missingText = stringResource(R.string.access_notifications_missing),
            ),
            onClick = onRequestNotifications,
            kind = ActionRowKind.Navigation,
        )
        ActionRow(
            title = stringResource(R.string.access_dnd_title),
            subtitle = accessSummary(
                granted = state.access.dnd,
                grantedText = stringResource(R.string.access_dnd_granted),
                missingText = stringResource(R.string.access_dnd_missing),
            ),
            onClick = onRequestDnd,
            kind = ActionRowKind.Navigation,
        )
        ActionRow(
            title = stringResource(R.string.access_full_screen_title),
            subtitle = accessSummary(
                granted = state.access.fullScreenAlarms,
                grantedText = stringResource(R.string.access_full_screen_granted),
                missingText = stringResource(R.string.access_full_screen_missing),
            ),
            onClick = onRequestFullScreen,
            kind = ActionRowKind.Navigation,
        )
        ActionRow(
            title = stringResource(R.string.access_contacts_title),
            subtitle = contactsPhoneSummary(state.access),
            onClick = onRequestContacts,
            kind = ActionRowKind.Navigation,
        )
        ActionRow(
            title = stringResource(R.string.access_location_title),
            subtitle = locationSummary(state.access),
            onClick = onRequestLocation,
            kind = ActionRowKind.Navigation,
        )
        ActionRow(
            title = stringResource(R.string.access_calendar_read_title),
            subtitle = accessSummary(
                granted = state.access.calendarRead,
                grantedText = stringResource(R.string.access_calendar_read_granted),
                missingText = stringResource(R.string.access_calendar_read_missing),
            ),
            onClick = onRequestCalendarRead,
            kind = ActionRowKind.Navigation,
        )
        ActionRow(
            title = stringResource(R.string.access_calendar_write_title),
            subtitle = accessSummary(
                granted = state.access.calendarWrite,
                grantedText = stringResource(R.string.access_calendar_write_granted),
                missingText = stringResource(R.string.access_calendar_write_missing),
            ),
            onClick = onRequestCalendarWrite,
            kind = ActionRowKind.Navigation,
        )
        ActionRow(
            title = stringResource(R.string.access_sms_title),
            subtitle = accessSummary(
                granted = state.access.sms,
                grantedText = stringResource(R.string.access_sms_granted),
                missingText = stringResource(R.string.access_sms_missing),
            ),
            onClick = onRequestSms,
            kind = ActionRowKind.Navigation,
        )

        SectionLabel(stringResource(R.string.section_tools))
        state.tools.forEach { tool ->
            SwitchRow(
                title = tool.label,
                subtitle = tool.description,
                checked = tool.enabled,
                onCheckedChange = { enabled -> onToggleTool(tool.id, enabled) },
            )
        }

        SectionLabel(stringResource(R.string.section_apps))
        ActionRow(
            title = stringResource(R.string.apps_blocked_title),
            subtitle = blockedSummary(state.blockedCount),
            onClick = onBlockedApps,
            kind = ActionRowKind.Navigation,
        )
    }
}

@Composable
private fun bridgeSummary(bridge: BridgeState): String = when {
    bridge.connected -> stringResource(R.string.bridge_status_connected)
    bridge.running -> stringResource(R.string.bridge_status_connecting)
    bridge.lastStartFailure != null ->
        stringResource(R.string.bridge_status_failed, bridge.lastStartFailure)
    else -> stringResource(R.string.bridge_status_stopped)
}

@Composable
private fun accessSummary(granted: Boolean, grantedText: String, missingText: String): String =
    if (granted) {
        stringResource(R.string.access_granted, grantedText)
    } else {
        stringResource(R.string.access_missing, missingText)
    }

@Composable
private fun contactsPhoneSummary(state: AccessState): String {
    val status = stringResource(
        when {
            state.contacts && state.calls -> R.string.access_state_granted
            !state.contacts && !state.calls -> R.string.access_state_missing
            else -> R.string.access_state_partial
        },
    )
    val separator = stringResource(R.string.access_separator)
    val detail = buildList {
        add(
            stringResource(
                if (state.contacts) {
                    R.string.access_contacts_allowed
                } else {
                    R.string.access_contacts_missing
                },
            ),
        )
        add(
            stringResource(
                if (state.calls) R.string.access_calls_allowed else R.string.access_calls_missing,
            ),
        )
    }.joinToString(separator)
    val hint = stringResource(
        if (state.contacts && state.calls) {
            R.string.access_contacts_hint_granted
        } else {
            R.string.access_contacts_hint_missing
        },
    )
    return stringResource(R.string.access_contacts_summary, status, detail, hint)
}

@Composable
private fun locationSummary(state: AccessState): String = accessSummary(
    granted = state.location,
    grantedText = stringResource(
        if (state.preciseLocation) {
            R.string.access_location_granted_precise
        } else {
            R.string.access_location_granted_coarse
        },
    ),
    missingText = stringResource(R.string.access_location_missing),
)

@Composable
private fun blockedSummary(count: Int): String {
    if (count == 0) return stringResource(R.string.apps_blocked_none)
    return pluralStringResource(R.plurals.apps_blocked_count, count, count)
}

@Preview(showBackground = true)
@Composable
internal fun PermissionsScreenPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    PermissionsScreen(
        state = PermissionsUiState(
            actionsEnabled = true,
            backgroundEnabled = true,
            bridgeStopped = false,
            bridge = BridgeState(running = true, connected = true),
            access = AccessState(
                notifications = true,
                dnd = false,
                fullScreenAlarms = true,
                contacts = true,
                calls = true,
                location = true,
                preciseLocation = false,
                calendarRead = true,
                calendarWrite = false,
                sms = false,
            ),
            tools = listOf(
                ToolAccess(
                    id = "call",
                    label = "Call a contact",
                    description = "Place a call after you confirm the name.",
                    enabled = true,
                ),
                ToolAccess(
                    id = "sms",
                    label = "Read SMS",
                    description = "Read the latest message from a contact.",
                    enabled = false,
                ),
            ),
            blockedCount = 2,
        ),
        onBack = {},
        onToggleActions = {},
        onToggleBackground = {},
        onStartBridge = {},
        onToggleTool = { _, _ -> },
        onRequestNotifications = {},
        onRequestDnd = {},
        onRequestFullScreen = {},
        onRequestContacts = {},
        onRequestLocation = {},
        onRequestCalendarRead = {},
        onRequestCalendarWrite = {},
        onRequestSms = {},
        onBlockedApps = {},
    )
}
