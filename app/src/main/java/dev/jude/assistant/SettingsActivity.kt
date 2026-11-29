package dev.jude.assistant

import android.app.role.RoleManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import dev.jude.assistant.databinding.ActivitySettingsBinding

/** The settings hub: each section opens a focused sub-screen. */
class SettingsActivity : JudeActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private lateinit var views: SettingsViews

    private val assistantRoleRequest =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { buildContent() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        views = SettingsViews(
            this,
            binding.root,
            binding.header,
            binding.title,
            binding.back,
            binding.content,
        )
    }

    override fun onResume() {
        super.onResume()
        // Spotify, access grants, and the action list change outside this screen.
        buildContent()
    }

    private fun buildContent() {
        binding.content.removeAllViews()

        views.section(getString(R.string.section_assistant))
        assistantRow()
        views.buttonRow(
            getString(R.string.settings_model_title),
            getString(R.string.settings_model_summary),
        ) { open(AssistantSettingsActivity::class.java) }
        connectionRow()
        devicesRow()

        views.section(getString(R.string.section_appearance))
        // The base activity already resolved the theme for this instance: no second store read.
        val theme = appliedTheme
        views.buttonRow(
            getString(R.string.settings_theme_row),
            getString(R.string.settings_theme_summary, theme.label, theme.tagline),
        ) { open(ThemeActivity::class.java) }

        views.section(getString(R.string.section_voice_input))
        views.buttonRow(
            getString(R.string.voice_settings_title),
            getString(
                when {
                    VoiceSettings.spokenReplies(this) && VoiceSettings.autoSend(this) ->
                        R.string.settings_voice_spoken_auto
                    VoiceSettings.spokenReplies(this) ->
                        R.string.settings_voice_spoken_tap
                    VoiceSettings.autoSend(this) ->
                        R.string.settings_voice_text_auto
                    else ->
                        R.string.settings_voice_text_tap
                },
            ),
        ) { open(VoiceSettingsActivity::class.java) }

        views.section(getString(R.string.section_proactive))
        views.buttonRow(getString(R.string.briefings_title), briefingsSummary()) {
            open(BriefingsActivity::class.java)
        }
        views.buttonRow(getString(R.string.automations_title), automationsSummary()) {
            open(AutomationsActivity::class.java)
        }

        views.section(getString(R.string.section_integrations))
        views.buttonRow(
            getString(R.string.integrations_title),
            getString(R.string.settings_integrations_summary, spotifySummary()),
        ) { open(IntegrationsActivity::class.java) }
        views.buttonRow(
            getString(R.string.settings_mcp_title),
            getString(R.string.settings_mcp_summary),
        ) { open(McpServersActivity::class.java) }

        views.section(getString(R.string.section_actions))
        views.buttonRow(
            getString(R.string.action_permissions_title),
            actionSummary(),
        ) { open(ActionPermissionsActivity::class.java) }

        views.section(getString(R.string.notif_rules_section))
        views.buttonRow(
            getString(R.string.notif_rules_title),
            notificationRulesSummary(),
        ) { open(NotificationRulesActivity::class.java) }

        views.section(getString(R.string.section_privacy))
        views.buttonRow(
            getString(R.string.screen_awareness_title),
            screenAwarenessSummary(),
        ) { open(ScreenAwarenessActivity::class.java) }

        views.section(getString(R.string.section_history))
        views.buttonRow(getString(R.string.action_history_title), historySummary()) {
            open(ActionHistoryActivity::class.java)
        }

        views.section(getString(R.string.section_reliability))
        views.buttonRow(
            getString(R.string.settings_background_reliability_title),
            reliabilitySummary(),
        ) { open(BackgroundReliabilityActivity::class.java) }
        views.buttonRow(
            getString(R.string.settings_diagnostics_title),
            getString(R.string.settings_diagnostics_summary),
        ) { open(DiagnosticsActivity::class.java) }

        views.section(getString(R.string.backup_section_data))
        views.buttonRow(
            getString(R.string.backup_settings_title),
            getString(R.string.backup_settings_summary),
        ) { open(BackupActivity::class.java) }

        views.section(getString(R.string.section_developer))
        views.buttonRow(
            getString(R.string.settings_developer_tests),
            getString(R.string.settings_developer_tests_subtitle),
        ) {
            startActivity(
                Intent(this, ConversationActivity::class.java)
                    .putExtra(ConversationActivity.EXTRA_DEV_TESTS, true),
            )
        }

        views.section(getString(R.string.section_about))
        views.infoRow(
            getString(R.string.settings_version),
            getString(R.string.settings_version_value, BuildConfig.VERSION_NAME),
        )
    }

    private fun open(activity: Class<*>) {
        startActivity(Intent(this, activity))
    }

    private fun connectionRow() {
        val config = BackendConfig(this)
        val pairing = config.pairing
        val summary = if (pairing == null) {
            "Not paired. Tap to enter your laptop's host and a pairing code."
        } else {
            "${pairing.serverName} · ${pairing.baseUrl}"
        }
        views.buttonRow("Connection", summary) { open(ConnectionActivity::class.java) }
    }

    /**
     * The paired devices the backend last listed. The screen writes the cache after a successful
     * `GET /devices`; this row never calls the network, so the hub stays instant.
     */
    private fun devicesRow() {
        val pairing = BackendConfig(this).pairing
        val summary = if (pairing == null) {
            getString(R.string.settings_devices_not_paired)
        } else {
            devicesSummary()
        }
        views.buttonRow(getString(R.string.settings_devices_title), summary) {
            open(DevicesActivity::class.java)
        }
    }

    private fun devicesSummary(): String {
        val cached = DevicesSummaryCache.read(this)
            ?: return getString(R.string.settings_devices_unloaded)
        val (count, lastSeen) = cached
        val countText = resources.getQuantityString(R.plurals.settings_devices_count, count, count)
        val seenText = DevicesView.lastSeenLabel(lastSeen, System.currentTimeMillis())
            ?.let { getString(R.string.settings_devices_last_seen, it) }
            ?: getString(R.string.settings_devices_never_seen)
        return getString(R.string.settings_devices_summary, countText, seenText)
    }

    /**
     * The assistant role is what wires the system gesture to Jude. The role request dialog is the
     * only supported way to grant it, so this row drives that and reports the result.
     */
    private fun assistantRow() {
        val roles = getSystemService(RoleManager::class.java)
        val available = roles?.isRoleAvailable(RoleManager.ROLE_ASSISTANT) == true
        val held = available && roles!!.isRoleHeld(RoleManager.ROLE_ASSISTANT)
        when {
            held -> views.infoRow(
                getString(R.string.assistant_role),
                getString(R.string.assistant_role_held),
            )
            available -> views.buttonRow(
                getString(R.string.assistant_role),
                getString(R.string.assistant_role_missing),
            ) {
                assistantRoleRequest.launch(roles!!.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT))
            }
            else -> views.infoRow(
                getString(R.string.assistant_role),
                getString(R.string.assistant_role_unavailable),
            )
        }
    }

    private fun briefingsSummary(): String {
        val store = BriefingStore(this)
        val briefings = store.all()
        val enabled = briefings.count { it.enabled }
        return when {
            briefings.isEmpty() -> "Off · add a briefing to get a notification at a set time"
            !store.enabled() -> "Paused · $enabled scheduled"
            enabled == 0 -> "On · every briefing is switched off"
            enabled == 1 -> "On · 1 briefing scheduled"
            else -> "On · $enabled briefings scheduled"
        }
    }

    private fun automationsSummary(): String {
        val automations = AutomationStore(this).all()
        if (automations.isEmpty()) {
            return getString(R.string.automations_settings_summary_empty)
        }
        val enabled = automations.count { it.enabled }
        val count = if (enabled == 0) automations.size else enabled
        val plural = if (enabled == 0) {
            R.plurals.automations_settings_summary_paused
        } else {
            R.plurals.automations_settings_summary_enabled
        }
        return resources.getQuantityString(plural, count, count)
    }

    private fun spotifySummary(): String = getString(
        when {
            !SpotifyAuth.configured() -> R.string.spotify_not_configured
            SpotifyAuth.isConnected(this) -> R.string.spotify_connected
            else -> R.string.spotify_not_connected
        },
    )

    private fun actionSummary(): String {
        var missing = 0
        if (!CapabilityState.notificationAccess(this)) missing++
        if (!CapabilityState.dndAccess(this)) missing++
        if (!CapabilityState.fullScreenIntentAccess(this)) missing++
        if (!CapabilityState.contactsGranted(this) || !CapabilityState.callGranted(this)) missing++
        if (!CapabilityState.locationGranted(this)) missing++
        if (!CapabilityState.calendarGranted(this)) missing++
        // Writes are a separate grant, so reading access alone is not the whole calendar story.
        if (!CapabilityState.calendarWriteGranted(this)) missing++
        val access = when (missing) {
            0 -> getString(R.string.settings_access_all)
            else -> resources.getQuantityString(
                R.plurals.settings_access_missing_items,
                missing,
                missing,
            )
        }
        val enabled = PhoneAction.entries.count { ActionSettings.isToolEnabled(this, it.id) }
        val tools = resources.getQuantityString(
            R.plurals.settings_tools_enabled,
            enabled,
            enabled,
        )
        return getString(R.string.settings_action_summary, access, tools)
    }

    private fun screenAwarenessSummary(): String = getString(
        when {
            !ScreenSettings.enabled(this) -> R.string.screen_awareness_settings_summary_off
            !CapabilityState.accessibilityGranted(this) ->
                R.string.screen_awareness_settings_summary_missing
            ScreenSettings.askEveryTime(this) -> R.string.screen_awareness_settings_summary_ask
            else -> R.string.screen_awareness_settings_summary_direct
        },
    )

    private fun notificationRulesSummary(): String {
        val count = NotificationRules(this).all().size
        if (count == 0) return getString(R.string.notif_rules_settings_summary_none)
        return resources.getQuantityString(R.plurals.notif_rules_summary_count, count, count)
    }

    private fun historySummary(): String {
        val count = EventLog.actionHistory(this).size
        return if (count == 0) {
            getString(R.string.settings_history_empty)
        } else {
            resources.getQuantityString(R.plurals.settings_history_summary, count, count)
        }
    }

    private fun reliabilitySummary(): String {
        val ready = reliabilityReadyCount(
            listOf(
                reliabilityState(
                    ReliabilityItem.BATTERY,
                    CapabilityState.batteryOptimizationIgnored(this),
                ),
                reliabilityState(ReliabilityItem.AUTOSTART, granted = false),
                reliabilityState(
                    ReliabilityItem.NOTIFICATIONS,
                    CapabilityState.notificationsEnabled(this),
                ),
                reliabilityState(
                    ReliabilityItem.EXACT_ALARMS,
                    CapabilityState.exactAlarmsAllowed(this),
                ),
            ),
        )
        return getString(
            R.string.settings_background_reliability_summary,
            getString(R.string.settings_background_reliability_ready, ready),
        )
    }
}

