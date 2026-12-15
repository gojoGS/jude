package dev.jude.assistant.ui.automations

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import dev.jude.assistant.R
import dev.jude.assistant.theme.JudeTheme as JudeThemeKind
import dev.jude.assistant.ui.components.ActionButton
import dev.jude.assistant.ui.components.ActionRow
import dev.jude.assistant.ui.components.ActionRowKind
import dev.jude.assistant.ui.components.InfoRow
import dev.jude.assistant.ui.components.JudeScaffold
import dev.jude.assistant.ui.components.NavigationChevron
import dev.jude.assistant.ui.components.Paragraph
import dev.jude.assistant.ui.components.SectionLabel
import dev.jude.assistant.ui.theme.JudeTheme
import dev.jude.assistant.ui.theme.LocalJudeTheme

/** The editor callbacks, grouped so the list screen stays inside the parameter budget. */
internal data class AutomationEditorActions(
    val onChange: ((AutomationDraft) -> AutomationDraft) -> Unit,
    val onSave: () -> Unit,
    val onCancel: () -> Unit,
    val onDelete: () -> Unit,
    val onRunNow: () -> Unit,
    val onRequestLocation: () -> Unit,
)

/** Everything the automations screen can ask of its host. */
internal data class AutomationsActions(
    val onBack: () -> Unit,
    val onAdd: () -> Unit,
    val onOpen: (Long) -> Unit,
    val onToggle: (Long, Boolean) -> Unit,
    val onDismissNotice: () -> Unit,
    val editor: AutomationEditorActions,
)

/** The automations list, or the editor when one draft is open. */
@Composable
internal fun AutomationsScreen(state: AutomationsUiState, actions: AutomationsActions) {
    val editor = state.editor
    if (editor != null) {
        AutomationEditorScreen(
            draft = editor,
            capabilities = state.capabilities,
            notice = state.notice,
            actions = actions.editor,
        )
        return
    }
    val theme = LocalJudeTheme.current
    JudeScaffold(
        title = stringResource(R.string.automations_title),
        onBack = actions.onBack,
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = dimensionResource(R.dimen.ui_screen_horizontal)),
            contentPadding = PaddingValues(
                bottom = dimensionResource(R.dimen.ui_screen_bottom),
            ),
        ) {
            item {
                SectionLabel(stringResource(R.string.automations_section_list))
                Paragraph(stringResource(R.string.automations_intro))
            }
            items(state.warnings, key = { it.name }) { warning ->
                AutomationWarningRow(warning)
            }
            state.notice?.let { notice ->
                item(key = "notice") {
                    Paragraph(automationsNoticeText(notice))
                    ActionButton(
                        label = stringResource(R.string.close),
                        onClick = actions.onDismissNotice,
                    )
                }
            }
            if (state.rows.isEmpty()) {
                item(key = "empty") {
                    InfoRow(
                        title = stringResource(R.string.automations_empty_title),
                        subtitle = stringResource(R.string.automations_empty_subtitle),
                    )
                }
            } else {
                items(state.rows, key = { it.id }) { row ->
                    AutomationListRow(
                        row = row,
                        onOpen = { actions.onOpen(row.id) },
                        onToggle = { enabled -> actions.onToggle(row.id, enabled) },
                        switchColors = SwitchDefaults.colors(
                            checkedThumbColor = theme.components.switch.checkedThumb,
                            checkedTrackColor = theme.components.switch.checkedTrack,
                            checkedBorderColor = theme.components.switch.checkedBorder,
                            uncheckedThumbColor = theme.components.switch.uncheckedThumb,
                            uncheckedTrackColor = theme.components.switch.uncheckedTrack,
                            uncheckedBorderColor = theme.components.switch.checkedBorder,
                        ),
                    )
                }
            }
            item(key = "add") {
                ActionRow(
                    title = stringResource(R.string.automations_add),
                    subtitle = stringResource(R.string.automations_add_subtitle),
                    onClick = actions.onAdd,
                    kind = ActionRowKind.Navigation,
                )
            }
        }
    }
}

@Composable
internal fun automationsNoticeText(notice: AutomationsNotice): String = when (notice) {
    AutomationsNotice.LimitReached -> stringResource(R.string.automations_limit_reached)
    is AutomationsNotice.Message -> notice.text
}

@Composable
private fun AutomationWarningRow(warning: AutomationWarning) {
    val (title, subtitle) = when (warning) {
        AutomationWarning.NOTIFICATIONS_OFF ->
            R.string.reliability_notifications_title to R.string.automations_notifications_off
        AutomationWarning.EXACT_ALARMS_OFF ->
            R.string.reliability_exact_alarms_title to R.string.automations_exact_off
        AutomationWarning.NOTIFICATION_ACCESS_OFF ->
            R.string.access_notifications_title to R.string.automations_notification_access_off
        AutomationWarning.CALENDAR_ACCESS_OFF ->
            R.string.automations_calendar_access_title to R.string.automations_calendar_access_off
        AutomationWarning.LOCATION_ACCESS_OFF ->
            R.string.automations_location_access_title to R.string.automations_location_access_off
    }
    InfoRow(title = stringResource(title), subtitle = stringResource(subtitle))
}

@Composable
private fun AutomationListRow(
    row: AutomationRow,
    onOpen: () -> Unit,
    onToggle: (Boolean) -> Unit,
    switchColors: SwitchColors,
) {
    val theme = LocalJudeTheme.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = dimensionResource(R.dimen.ui_row_min_height))
            .padding(vertical = dimensionResource(R.dimen.ui_row_vertical)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = LocalIndication.current,
                    onClick = onOpen,
                )
                .semantics(mergeDescendants = true) { role = Role.Button },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = row.title, style = theme.type.bodyStrong)
                Spacer(Modifier.height(dimensionResource(R.dimen.space_2)))
                Text(text = row.summary, style = theme.type.bodySmall)
                Spacer(Modifier.height(dimensionResource(R.dimen.space_2)))
                Text(text = row.lastRun, style = theme.type.bodySmall, color = theme.colors.onSurfaceMuted)
            }
            NavigationChevron()
        }
        Spacer(Modifier.width(dimensionResource(R.dimen.space_12)))
        Switch(
            checked = row.enabled,
            onCheckedChange = onToggle,
            modifier = Modifier.testTag("automation_switch_${row.id}"),
            colors = switchColors,
        )
    }
}

@Preview(showBackground = true)
@Composable
internal fun AutomationsScreenPreview() = JudeTheme(JudeThemeKind.PAPER) {
    AutomationsScreen(
        state = AutomationsUiState(
            rows = listOf(
                AutomationRow(
                    id = 1L,
                    title = "Morning coffee",
                    summary = "Every day at 07:00",
                    lastRun = "Ran today at 07:00",
                    enabled = true,
                ),
                AutomationRow(
                    id = 2L,
                    title = "Arrive home",
                    summary = "When Wi-Fi connects to Home",
                    lastRun = "Never run",
                    enabled = false,
                ),
            ),
            warnings = listOf(AutomationWarning.NOTIFICATIONS_OFF),
        ),
        actions = AutomationsActions(
            onBack = {},
            onAdd = {},
            onOpen = {},
            onToggle = { _, _ -> },
            onDismissNotice = {},
            editor = AutomationEditorActions({ it }, {}, {}, {}, {}, {}),
        ),
    )
}

@Preview(showBackground = true)
@Composable
internal fun AutomationWarningRowPreview() = JudeTheme(JudeThemeKind.PAPER) {
    AutomationWarningRow(AutomationWarning.EXACT_ALARMS_OFF)
}

@Preview(showBackground = true)
@Composable
internal fun AutomationListRowPreview() = JudeTheme(JudeThemeKind.PAPER) {
    AutomationListRow(
        row = AutomationRow(
            id = 1L,
            title = "Morning coffee",
            summary = "Every day at 07:00",
            lastRun = "Ran today at 07:00",
            enabled = true,
        ),
        onOpen = {},
        onToggle = {},
        switchColors = SwitchDefaults.colors(),
    )
}
