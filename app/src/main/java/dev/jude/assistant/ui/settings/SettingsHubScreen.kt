package dev.jude.assistant.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import dev.jude.assistant.BuildConfig
import dev.jude.assistant.R
import dev.jude.assistant.devices.DevicesView
import dev.jude.assistant.theme.JudeTheme as JudeThemeKind
import dev.jude.assistant.ui.components.ActionButton
import dev.jude.assistant.ui.components.ActionEmphasis
import dev.jude.assistant.ui.components.ActionRow
import dev.jude.assistant.ui.components.ActionRowKind
import dev.jude.assistant.ui.components.InfoRow
import dev.jude.assistant.ui.components.JudeDialog
import dev.jude.assistant.ui.components.JudeScreen
import dev.jude.assistant.ui.components.SectionLabel
import dev.jude.assistant.ui.navigation.JudeRoute
import dev.jude.assistant.ui.theme.JudeTheme

@Composable
fun SettingsHubScreen(
    state: SettingsHubState,
    onBack: () -> Unit,
    onOpenRoute: (JudeRoute) -> Unit,
    onRequestAssistantRole: () -> Unit,
    onOpenDeveloperTests: () -> Unit,
    obtainium: ObtainiumActions,
) {
    JudeScreen(title = stringResource(R.string.settings_title), onBack = onBack) {
        AssistantSection(state, onOpenRoute, onRequestAssistantRole)
        AppearanceSection(state, onOpenRoute)
        VoiceSection(state, onOpenRoute)
        ProactiveSection(state, onOpenRoute)
        IntegrationsSection(state, onOpenRoute)
        ActionsSection(state, onOpenRoute)
        NotificationsSection(state, onOpenRoute)
        HistorySection(state, onOpenRoute)
        ReliabilitySection(state, onOpenRoute)
        DataSection(onOpenRoute)
        DeveloperSection(onOpenDeveloperTests)
        AppSection(obtainium)
        AboutSection()
    }
}

@Composable
private fun AssistantSection(
    state: SettingsHubState,
    onOpenRoute: (JudeRoute) -> Unit,
    onRequestAssistantRole: () -> Unit,
) {
    SectionLabel(stringResource(R.string.section_assistant))
    when {
        state.maintenance.roleHeld -> InfoRow(
            title = stringResource(R.string.assistant_role),
            subtitle = stringResource(R.string.assistant_role_held),
        )
        state.maintenance.roleAvailable -> ActionButton(
            label = stringResource(R.string.assistant_role_request),
            onClick = onRequestAssistantRole,
            emphasis = ActionEmphasis.Primary,
        )
        else -> InfoRow(
            title = stringResource(R.string.assistant_role),
            subtitle = stringResource(R.string.assistant_role_unavailable),
        )
    }
    ActionRow(
        title = stringResource(R.string.settings_model_title),
        subtitle = stringResource(R.string.settings_model_summary),
        onClick = { onOpenRoute(JudeRoute.Assistant) },
        kind = ActionRowKind.Navigation,
    )
    ActionRow(
        title = stringResource(R.string.settings_connection_title),
        subtitle = connectionSummary(state.connection),
        onClick = { onOpenRoute(JudeRoute.Connection) },
        kind = ActionRowKind.Navigation,
    )
    ActionRow(
        title = stringResource(R.string.settings_devices_title),
        subtitle = devicesSummary(state.devices),
        onClick = { onOpenRoute(JudeRoute.Devices) },
        kind = ActionRowKind.Navigation,
    )
}

@Composable
private fun AppearanceSection(state: SettingsHubState, onOpenRoute: (JudeRoute) -> Unit) {
    SectionLabel(stringResource(R.string.section_appearance))
    ActionRow(
        title = stringResource(R.string.settings_theme_row),
        subtitle = stringResource(
            R.string.settings_theme_summary,
            state.theme.label,
            state.theme.tagline,
        ),
        onClick = { onOpenRoute(JudeRoute.Appearance) },
        kind = ActionRowKind.Navigation,
    )
}

@Composable
private fun VoiceSection(state: SettingsHubState, onOpenRoute: (JudeRoute) -> Unit) {
    SectionLabel(stringResource(R.string.section_voice_input))
    val summary = when {
        state.voice.spokenReplies && state.voice.autoSend -> R.string.settings_voice_spoken_auto
        state.voice.spokenReplies -> R.string.settings_voice_spoken_tap
        state.voice.autoSend -> R.string.settings_voice_text_auto
        else -> R.string.settings_voice_text_tap
    }
    ActionRow(
        title = stringResource(R.string.voice_settings_title),
        subtitle = stringResource(summary),
        onClick = { onOpenRoute(JudeRoute.Voice) },
        kind = ActionRowKind.Navigation,
    )
    ActionRow(
        title = stringResource(R.string.settings_car_mode_title),
        subtitle = stringResource(R.string.settings_car_mode_summary),
        onClick = { onOpenRoute(JudeRoute.CarMode) },
        kind = ActionRowKind.Navigation,
    )
}

@Composable
private fun ProactiveSection(state: SettingsHubState, onOpenRoute: (JudeRoute) -> Unit) {
    SectionLabel(stringResource(R.string.section_proactive))
    ActionRow(
        title = stringResource(R.string.briefings_title),
        subtitle = briefingsSummary(state.proactive.briefings),
        onClick = { onOpenRoute(JudeRoute.Briefings) },
        kind = ActionRowKind.Navigation,
    )
    ActionRow(
        title = stringResource(R.string.automations_title),
        subtitle = automationsSummary(state.proactive.automations),
        onClick = { onOpenRoute(JudeRoute.Automations) },
        kind = ActionRowKind.Navigation,
    )
}

@Composable
private fun IntegrationsSection(state: SettingsHubState, onOpenRoute: (JudeRoute) -> Unit) {
    SectionLabel(stringResource(R.string.section_integrations))
    ActionRow(
        title = stringResource(R.string.integrations_title),
        subtitle = stringResource(
            R.string.settings_integrations_summary,
            spotifySummary(state.integrations),
        ),
        onClick = { onOpenRoute(JudeRoute.Integrations) },
        kind = ActionRowKind.Navigation,
    )
    ActionRow(
        title = stringResource(R.string.settings_mcp_title),
        subtitle = stringResource(R.string.settings_mcp_summary),
        onClick = { onOpenRoute(JudeRoute.Mcp) },
        kind = ActionRowKind.Navigation,
    )
}

@Composable
private fun ActionsSection(state: SettingsHubState, onOpenRoute: (JudeRoute) -> Unit) {
    SectionLabel(stringResource(R.string.section_actions))
    ActionRow(
        title = stringResource(R.string.action_permissions_title),
        subtitle = actionSummary(state.actions),
        onClick = { onOpenRoute(JudeRoute.Permissions) },
        kind = ActionRowKind.Navigation,
    )
}

@Composable
private fun NotificationsSection(state: SettingsHubState, onOpenRoute: (JudeRoute) -> Unit) {
    SectionLabel(stringResource(R.string.notif_rules_section))
    ActionRow(
        title = stringResource(R.string.notif_rules_title),
        subtitle = notificationRulesSummary(state.maintenance.notificationRulesCount),
        onClick = { onOpenRoute(JudeRoute.NotificationRules) },
        kind = ActionRowKind.Navigation,
    )
}

@Composable
private fun HistorySection(state: SettingsHubState, onOpenRoute: (JudeRoute) -> Unit) {
    SectionLabel(stringResource(R.string.section_history))
    ActionRow(
        title = stringResource(R.string.action_history_title),
        subtitle = historySummary(state.maintenance.historyCount),
        onClick = { onOpenRoute(JudeRoute.History) },
        kind = ActionRowKind.Navigation,
    )
}

@Composable
private fun ReliabilitySection(state: SettingsHubState, onOpenRoute: (JudeRoute) -> Unit) {
    SectionLabel(stringResource(R.string.section_reliability))
    ActionRow(
        title = stringResource(R.string.settings_background_reliability_title),
        subtitle = reliabilitySummary(state.maintenance),
        onClick = { onOpenRoute(JudeRoute.Reliability) },
        kind = ActionRowKind.Navigation,
    )
    ActionRow(
        title = stringResource(R.string.settings_diagnostics_title),
        subtitle = stringResource(R.string.settings_diagnostics_summary),
        onClick = { onOpenRoute(JudeRoute.Diagnostics) },
        kind = ActionRowKind.Navigation,
    )
}

@Composable
private fun reliabilitySummary(maintenance: HubMaintenance): String {
    val subtitle = reliabilitySubtitle(maintenance.reliabilityReady, maintenance.reliabilityRegressed > 0)
    return when (subtitle) {
        ReliabilitySubtitle.Regressed -> stringResource(R.string.settings_background_reliability_regressed)
        is ReliabilitySubtitle.Ready -> stringResource(
            R.string.settings_background_reliability_summary,
            stringResource(R.string.settings_background_reliability_ready, subtitle.ready),
        )
    }
}

@Composable
private fun DataSection(onOpenRoute: (JudeRoute) -> Unit) {
    SectionLabel(stringResource(R.string.backup_section_data))
    ActionRow(
        title = stringResource(R.string.backup_settings_title),
        subtitle = stringResource(R.string.backup_settings_summary),
        onClick = { onOpenRoute(JudeRoute.Backup) },
        kind = ActionRowKind.Navigation,
    )
}

@Composable
private fun DeveloperSection(onOpenDeveloperTests: () -> Unit) {
    SectionLabel(stringResource(R.string.section_developer))
    ActionRow(
        title = stringResource(R.string.settings_developer_tests),
        subtitle = stringResource(R.string.settings_developer_tests_subtitle),
        onClick = onOpenDeveloperTests,
        kind = ActionRowKind.Navigation,
    )
}

@Composable
private fun AppSection(obtainium: ObtainiumActions) {
    SectionLabel(stringResource(R.string.section_app))
    var obtainiumMissing by rememberSaveable { mutableStateOf(false) }
    ActionRow(
        title = stringResource(R.string.settings_obtainium_title),
        subtitle = stringResource(R.string.settings_obtainium_summary),
        onClick = { if (!obtainium.openSource()) obtainiumMissing = true },
        kind = ActionRowKind.Navigation,
    )
    if (obtainiumMissing) {
        JudeDialog(
            title = stringResource(R.string.settings_obtainium_missing_title),
            text = stringResource(R.string.settings_obtainium_missing_body),
            confirmLabel = stringResource(R.string.settings_obtainium_open_releases),
            onConfirm = {
                obtainiumMissing = false
                obtainium.openReleases()
            },
            onDismiss = { obtainiumMissing = false },
            dismissLabel = stringResource(R.string.close),
        )
    }
}

@Composable
private fun AboutSection() {
    SectionLabel(stringResource(R.string.section_about))
    InfoRow(
        title = stringResource(R.string.settings_version),
        subtitle = stringResource(R.string.settings_version_value, BuildConfig.VERSION_NAME),
    )
}

@Composable
private fun connectionSummary(state: HubConnectionState): String {
    if (!state.paired) return stringResource(R.string.settings_connection_unpaired)
    val fallbackName = stringResource(R.string.app_name)
    return stringResource(
        R.string.settings_connection_paired,
        state.serverName.ifBlank { fallbackName },
        state.baseUrl,
    )
}

@Composable
private fun devicesSummary(state: HubDevices): String {
    if (!state.paired) return stringResource(R.string.settings_devices_not_paired)
    if (!state.loaded) return stringResource(R.string.settings_devices_unloaded)
    val countText = pluralStringResource(
        R.plurals.settings_devices_count,
        state.count,
        state.count,
    )
    val lastSeen = DevicesView.lastSeenLabel(state.lastSeenAt, System.currentTimeMillis())
    val seenText = if (lastSeen != null) {
        stringResource(R.string.settings_devices_last_seen, lastSeen)
    } else {
        stringResource(R.string.settings_devices_never_seen)
    }
    return stringResource(R.string.settings_devices_summary, countText, seenText)
}

@Composable
private fun briefingsSummary(state: HubBriefings): String = when {
    state.total == 0 -> stringResource(R.string.settings_briefings_empty)
    !state.masterEnabled -> pluralStringResource(R.plurals.settings_briefings_paused, state.enabledCount, state.enabledCount)
    state.enabledCount == 0 -> stringResource(R.string.settings_briefings_all_off)
    state.enabledCount == 1 -> stringResource(R.string.settings_briefings_one)
    else -> pluralStringResource(R.plurals.settings_briefings_many, state.enabledCount, state.enabledCount)
}

@Composable
private fun automationsSummary(state: HubAutomations): String {
    if (state.total == 0) return stringResource(R.string.automations_settings_summary_empty)
    val paused = state.enabledCount == 0
    val count = if (paused) state.total else state.enabledCount
    val plural = if (paused) {
        R.plurals.automations_settings_summary_paused
    } else {
        R.plurals.automations_settings_summary_enabled
    }
    return pluralStringResource(plural, count, count)
}

@Composable
private fun spotifySummary(state: HubSpotify): String = stringResource(
    when {
        !state.configured -> R.string.spotify_not_configured
        state.connected -> R.string.spotify_connected
        else -> R.string.spotify_not_connected
    },
)

@Composable
private fun actionSummary(state: HubAccess): String {
    val access = if (state.missing == 0) {
        stringResource(R.string.settings_access_all)
    } else {
        pluralStringResource(
            R.plurals.settings_access_missing_items,
            state.missing,
            state.missing,
        )
    }
    val tools = pluralStringResource(
        R.plurals.settings_tools_enabled,
        state.enabledTools,
        state.enabledTools,
    )
    return stringResource(R.string.settings_action_summary, access, tools)
}

@Composable
private fun notificationRulesSummary(count: Int): String {
    if (count == 0) return stringResource(R.string.notif_rules_settings_summary_none)
    return pluralStringResource(R.plurals.notif_rules_summary_count, count, count)
}

@Composable
private fun historySummary(count: Int): String {
    if (count == 0) return stringResource(R.string.settings_history_empty)
    return pluralStringResource(R.plurals.settings_history_summary, count, count)
}

private fun hubPreviewState() = SettingsHubState(
    theme = JudeThemeKind.SEVEN_INCH,
    connection = HubConnectionState(
        paired = true,
        serverName = "Jude server",
        baseUrl = "https://jude.local:8443",
    ),
    devices = HubDevices(
        paired = true,
        loaded = true,
        count = 3,
        lastSeenAt = System.currentTimeMillis() - 60_000L,
    ),
    voice = HubVoiceState(spokenReplies = true, autoSend = true),
    proactive = HubProactiveState(
        briefings = HubBriefings(total = 2, enabledCount = 1, masterEnabled = true),
        automations = HubAutomations(total = 3, enabledCount = 2),
    ),
    integrations = HubSpotify(configured = true, connected = true),
    actions = HubAccess(missing = 1, enabledTools = 6),
    maintenance = HubMaintenance(
        historyCount = 12,
        notificationRulesCount = 2,
        reliabilityReady = 3,
        roleAvailable = true,
        roleHeld = true,
    ),
)

@Preview(showBackground = true)
@Composable
internal fun SettingsHubScreenPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    SettingsHubScreen(
        state = hubPreviewState(),
        onBack = {},
        onOpenRoute = {},
        onRequestAssistantRole = {},
        onOpenDeveloperTests = {},
        obtainium = ObtainiumActions(openSource = { false }, openReleases = {}),
    )
}

@Preview(showBackground = true)
@Composable
internal fun AssistantSectionPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    AssistantSection(state = hubPreviewState(), onOpenRoute = {}, onRequestAssistantRole = {})
}

@Preview(showBackground = true)
@Composable
internal fun AppearanceSectionPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    AppearanceSection(state = hubPreviewState(), onOpenRoute = {})
}

@Preview(showBackground = true)
@Composable
internal fun VoiceSectionPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    VoiceSection(state = hubPreviewState(), onOpenRoute = {})
}

@Preview(showBackground = true)
@Composable
internal fun ProactiveSectionPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    ProactiveSection(state = hubPreviewState(), onOpenRoute = {})
}

@Preview(showBackground = true)
@Composable
internal fun IntegrationsSectionPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    IntegrationsSection(state = hubPreviewState(), onOpenRoute = {})
}

@Preview(showBackground = true)
@Composable
internal fun ActionsSectionPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    ActionsSection(state = hubPreviewState(), onOpenRoute = {})
}

@Preview(showBackground = true)
@Composable
internal fun NotificationsSectionPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    NotificationsSection(state = hubPreviewState(), onOpenRoute = {})
}

@Preview(showBackground = true)
@Composable
internal fun HistorySectionPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    HistorySection(state = hubPreviewState(), onOpenRoute = {})
}

@Preview(showBackground = true)
@Composable
internal fun ReliabilitySectionPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    ReliabilitySection(state = hubPreviewState(), onOpenRoute = {})
}

@Preview(showBackground = true)
@Composable
internal fun DataSectionPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    DataSection(onOpenRoute = {})
}

@Preview(showBackground = true)
@Composable
internal fun DeveloperSectionPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    DeveloperSection(onOpenDeveloperTests = {})
}

@Preview(showBackground = true)
@Composable
internal fun AppSectionPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    AppSection(obtainium = ObtainiumActions(openSource = { false }, openReleases = {}))
}

@Preview(showBackground = true)
@Composable
internal fun AboutSectionPreview() = JudeTheme(JudeThemeKind.SEVEN_INCH) {
    AboutSection()
}
