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

        views.section("ASSISTANT")
        views.buttonRow(
            "Model & limits",
            "Choose the model and how many tool steps a turn may use",
        ) { open(AssistantSettingsActivity::class.java) }
        assistantRow()
        connectionRow()

        views.section("APPEARANCE")
        val theme = ThemeStore.current(this)
        views.buttonRow(
            "Theme",
            "${theme.label} · ${theme.tagline}",
        ) { open(ThemeActivity::class.java) }

        views.section("VOICE & INPUT")
        val voiceSummary = if (VoiceSettings.spokenReplies(this)) {
            " · ${VoiceSettings.defaultVoice(this)} ${VoiceProfile.speedLabel(VoiceSettings.speed(this))}"
        } else {
            ""
        }
        views.buttonRow(
            "Voice & input",
            when {
                VoiceSettings.spokenReplies(this) && VoiceSettings.autoSend(this) ->
                    "Spoken replies on · auto-send"
                VoiceSettings.spokenReplies(this) ->
                    "Spoken replies on · tap to send"
                VoiceSettings.autoSend(this) ->
                    "Text only · auto-send"
                else ->
                    "Text only · tap to send"
            } + voiceSummary,
        ) { open(VoiceSettingsActivity::class.java) }

        views.section("PROACTIVE")
        views.buttonRow("Briefings", briefingsSummary()) {
            open(BriefingsActivity::class.java)
        }

        views.section("INTEGRATIONS")
        views.buttonRow(
            "Integrations",
            "${spotifySummary()} · Google Workspace via your laptop",
        ) { open(IntegrationsActivity::class.java) }

        views.section("ACTIONS")
        views.buttonRow(
            "Action permissions",
            actionSummary(),
        ) { open(ActionPermissionsActivity::class.java) }

        views.section("HISTORY")
        views.buttonRow("Action history", historySummary()) {
            open(ActionHistoryActivity::class.java)
        }

        views.section("DEVELOPER")
        views.buttonRow(
            "Developer tests",
            "Speech playback and microphone loopback checks",
        ) {
            startActivity(
                Intent(this, ConversationActivity::class.java)
                    .putExtra(ConversationActivity.EXTRA_DEV_TESTS, true),
            )
        }
        views.buttonRow(
            "Phase 0 diagnostics",
            "Connection, microphone, and audio diagnostics",
        ) { open(MainActivity::class.java) }

        views.section("ABOUT")
        views.infoRow("Version", "Jude ${BuildConfig.VERSION_NAME}")
    }

    private fun open(activity: Class<*>) {
        startActivity(Intent(this, activity))
    }

    private fun connectionRow() {
        val pairing = BackendPairing.current(this)
        val summary = if (pairing == null) {
            "Not paired. Tap to enter your laptop's host and a pairing code."
        } else {
            "${pairing.serverName} · ${pairing.baseUrl}"
        }
        views.buttonRow("Connection", summary) { open(ConnectionActivity::class.java) }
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
                "Digital assistant",
                "Jude is the assistant. Long-press Power to open it.",
            )
            available -> views.buttonRow(
                "Digital assistant",
                "Not set. Tap to make Jude the assistant, then long-press Power.",
            ) {
                assistantRoleRequest.launch(roles!!.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT))
            }
            else -> views.infoRow(
                "Digital assistant",
                "This device does not let apps request the assistant role.",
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

    private fun spotifySummary(): String = when {
        !SpotifyAuth.configured() -> "Spotify not configured"
        SpotifyAuth.isConnected(this) -> "Spotify connected"
        else -> "Spotify not connected"
    }

    private fun actionSummary(): String {
        var missing = 0
        if (!CapabilityState.notificationAccess(this)) missing++
        if (!CapabilityState.dndAccess(this)) missing++
        if (!CapabilityState.fullScreenIntentAccess(this)) missing++
        if (!CapabilityState.contactsGranted(this) || !CapabilityState.callGranted(this)) missing++
        if (!CapabilityState.locationGranted(this)) missing++
        if (!CapabilityState.calendarGranted(this)) missing++
        val access = when (missing) {
            0 -> "All access granted"
            1 -> "1 access item missing"
            else -> "$missing access items missing"
        }
        val enabled = ActionSettings.TOOLS.keys.count { ActionSettings.isToolEnabled(this, it) }
        val tools = if (enabled == 1) "1 tool enabled" else "$enabled tools enabled"
        return "$access - $tools"
    }

    private fun historySummary(): String {
        val count = EventLog.actionHistory(this).size
        return if (count == 0) {
            "No actions yet. Every phone action will be listed here."
        } else {
            "The last $count ${if (count == 1) "action" else "actions"} Jude took on this phone."
        }
    }
}

