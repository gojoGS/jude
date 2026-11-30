package dev.jude.assistant.ui.settings

import android.app.role.RoleManager
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.jude.assistant.actions.ActionSettings
import dev.jude.assistant.actions.PhoneAction
import dev.jude.assistant.automation.AutomationStore
import dev.jude.assistant.automation.NotificationRules
import dev.jude.assistant.backend.BackendConfig
import dev.jude.assistant.backend.SpotifyAuth
import dev.jude.assistant.briefing.BriefingStore
import dev.jude.assistant.capture.ScreenSettings
import dev.jude.assistant.devices.DevicesSummaryCache
import dev.jude.assistant.diagnostics.EventLog
import dev.jude.assistant.diagnostics.ReliabilityGrants
import dev.jude.assistant.diagnostics.ReliabilityItem
import dev.jude.assistant.diagnostics.ReliabilityWatchStore
import dev.jude.assistant.diagnostics.currentReliabilityGrants
import dev.jude.assistant.diagnostics.openReliabilityRegressions
import dev.jude.assistant.diagnostics.reliabilityReadyCount
import dev.jude.assistant.diagnostics.reliabilityState
import dev.jude.assistant.platform.CapabilityState
import javax.inject.Inject

/** The live facts behind the settings hub subtitles, read once per resume. */
data class HubSnapshot(
    val devices: HubDevices,
    val briefings: HubBriefings,
    val automations: HubAutomations,
    val spotify: HubSpotify,
    val access: HubAccess,
    val screen: HubScreen,
    val maintenance: HubMaintenance,
)

data class HubDevices(
    val paired: Boolean,
    val loaded: Boolean,
    val count: Int,
    val lastSeenAt: Long?,
)

data class HubBriefings(
    val total: Int,
    val enabledCount: Int,
    val masterEnabled: Boolean,
)

data class HubAutomations(val total: Int, val enabledCount: Int)

data class HubSpotify(val configured: Boolean, val connected: Boolean)

data class HubAccess(val missing: Int, val enabledTools: Int)

data class HubScreen(val enabled: Boolean, val access: Boolean, val askEveryTime: Boolean)

data class HubMaintenance(
    val historyCount: Int,
    val notificationRulesCount: Int,
    val reliabilityReady: Int,
    val roleAvailable: Boolean,
    val roleHeld: Boolean,
    /** Grants a boot check found missing after they had been verified; 0 when none regressed. */
    val reliabilityRegressed: Int = 0,
)

/** Which subtitle the reliability row shows. A regression note wins over the ready count. */
internal sealed interface ReliabilitySubtitle {
    data class Ready(val ready: Int) : ReliabilitySubtitle
    data object Regressed : ReliabilitySubtitle
}

internal fun reliabilitySubtitle(ready: Int, regressed: Boolean): ReliabilitySubtitle =
    if (regressed) ReliabilitySubtitle.Regressed else ReliabilitySubtitle.Ready(ready)

/** A readable seam over the stores the hub summarizes but does not own. */
interface SettingsHubData {
    fun snapshot(): HubSnapshot
}

/**
 * Reads the same stores the legacy hub read on every resume. These are not settings values, so they
 * stay outside [dev.jude.assistant.data.SettingsRepository]; nothing here writes.
 */
class StoreSettingsHubData @Inject constructor(
    @ApplicationContext private val context: Context,
) : SettingsHubData {

    override fun snapshot(): HubSnapshot {
        val pairing = BackendConfig(context).pairing
        val cachedDevices = DevicesSummaryCache.read(context)
        val briefingStore = BriefingStore(context)
        val briefings = briefingStore.all()
        val automations = AutomationStore(context).all()
        val roles = context.getSystemService(RoleManager::class.java)
        val roleAvailable = roles?.isRoleAvailable(RoleManager.ROLE_ASSISTANT) == true
        val grants = currentReliabilityGrants(context)
        return HubSnapshot(
            devices = HubDevices(
                paired = pairing != null,
                loaded = cachedDevices != null,
                count = cachedDevices?.first ?: 0,
                lastSeenAt = cachedDevices?.second,
            ),
            briefings = HubBriefings(
                total = briefings.size,
                enabledCount = briefings.count { it.enabled },
                masterEnabled = briefingStore.enabled(),
            ),
            automations = HubAutomations(
                total = automations.size,
                enabledCount = automations.count { it.enabled },
            ),
            spotify = HubSpotify(
                configured = SpotifyAuth.configured(),
                connected = SpotifyAuth.isConnected(context),
            ),
            access = HubAccess(
                missing = missingAccessCount(),
                enabledTools = PhoneAction.entries.count { ActionSettings.isToolEnabled(context, it.id) },
            ),
            screen = HubScreen(
                enabled = ScreenSettings.enabled(context),
                access = CapabilityState.accessibilityGranted(context),
                askEveryTime = ScreenSettings.askEveryTime(context),
            ),
            maintenance = HubMaintenance(
                historyCount = EventLog.actionHistory(context).size,
                notificationRulesCount = NotificationRules(context).all().size,
                reliabilityReady = reliabilityReady(grants),
                reliabilityRegressed = openReliabilityRegressions(
                    ReliabilityWatchStore(context).load(),
                    grants,
                ).size,
                roleAvailable = roleAvailable,
                roleHeld = roleAvailable && roles?.isRoleHeld(RoleManager.ROLE_ASSISTANT) == true,
            ),
        )
    }

    private fun missingAccessCount(): Int {
        var missing = 0
        if (!CapabilityState.notificationAccess(context)) missing++
        if (!CapabilityState.dndAccess(context)) missing++
        if (!CapabilityState.fullScreenIntentAccess(context)) missing++
        if (!CapabilityState.contactsGranted(context) || !CapabilityState.callGranted(context)) missing++
        if (!CapabilityState.locationGranted(context)) missing++
        if (!CapabilityState.calendarGranted(context)) missing++
        if (!CapabilityState.calendarWriteGranted(context)) missing++
        return missing
    }

    private fun reliabilityReady(grants: ReliabilityGrants): Int = reliabilityReadyCount(
        ReliabilityItem.entries.map { reliabilityState(it, grants.granted(it)) },
    )
}
