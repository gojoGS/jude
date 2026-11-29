package dev.jude.assistant

import android.content.ClipboardManager
import android.content.ClipData
import android.os.Bundle
import android.view.WindowInsets
import android.widget.Toast
import androidx.core.view.updatePadding
import dev.jude.assistant.databinding.ActivityDiagnosticsBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale


/**
 * Read-only snapshot of what usually needs adb to inspect: backend readiness, the model and step
 * limit, every relevant system grant, the enabled tool count, the reliability checklist, and the
 * last 20 event-log lines. The Copy report button turns the same data into plain text with no
 * token. Everything is re-read on resume and from the Refresh row.
 */
class DiagnosticsActivity : JudeActivity() {

    private lateinit var binding: ActivityDiagnosticsBinding
    private lateinit var views: SettingsViews

    private val eventTime = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    private val reportTime = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())

    private var health: HealthProbe? = null
    private var healthError: String? = null
    private var healthLoading = false

    private var settings: AssistantSettings? = null
    private var settingsError: String? = null
    private var settingsLoading = false

    private var generation = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)
        binding = ActivityDiagnosticsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        views = SettingsViews(
            this,
            binding.root,
            binding.header,
            binding.title,
            binding.back,
            binding.content,
        )
        binding.root.setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
            )
            binding.header.updatePadding(top = bars.top + dimen(R.dimen.space_10))
            binding.content.updatePadding(bottom = bars.bottom + dimen(R.dimen.space_32))
            insets
        }
        binding.root.requestApplyInsets()
    }

    override fun onResume() {
        super.onResume()
        // Grants can change in system Settings while this screen is behind another one.
        load()
    }

    private fun load() {
        val run = ++generation
        healthLoading = true
        health = null
        healthError = null
        settingsLoading = true
        settings = null
        settingsError = null
        render()

        val backend = JudeBackend(BackendConfig(this).connection)
        backend.health { result ->
            runOnUiThread {
                if (isFinishing || isDestroyed || run != generation) return@runOnUiThread
                healthLoading = false
                result.fold(
                    onSuccess = { health = it },
                    onFailure = { healthError = it.message ?: "no answer" },
                )
                render()
            }
        }
        backend.assistantSettings { result ->
            runOnUiThread {
                if (isFinishing || isDestroyed || run != generation) return@runOnUiThread
                settingsLoading = false
                result.fold(
                    onSuccess = { settings = it },
                    onFailure = { settingsError = it.message ?: "no answer" },
                )
                render()
            }
        }
    }

    // ------------------------------------------------------------------ rendering

    private fun render() {
        binding.content.removeAllViews()

        views.section(getString(R.string.section_report))
        views.buttonRow(
            getString(R.string.diagnostics_copy),
            getString(R.string.diagnostics_copy_subtitle),
        ) { copyReport() }
        views.buttonRow(
            getString(R.string.diagnostics_refresh),
            getString(R.string.diagnostics_refresh_subtitle),
        ) { load() }

        views.section(getString(R.string.section_backend_status))
        val config = BackendConfig(this)
        val pairing = config.pairing
        val connection = config.connection
        val notPaired = getString(R.string.diagnostics_not_paired)
        views.infoRow(
            getString(R.string.diagnostics_server),
            pairing?.serverName ?: notPaired,
        )
        views.infoRow(
            getString(R.string.diagnostics_backend_url),
            connection.url.ifBlank { notPaired },
        )
        views.infoRow(
            getString(R.string.diagnostics_device),
            pairing?.let { state ->
                listOfNotNull(
                    state.deviceName.ifBlank { "This phone" },
                    state.deviceId.takeIf { it.isNotBlank() && it != "legacy" },
                ).joinToString(" · ")
            } ?: notPaired,
        )
        views.infoRow(getString(R.string.diagnostics_health_title), healthSubtitle())

        views.section(getString(R.string.section_assistant_status))
        views.infoRow(getString(R.string.diagnostics_model), modelText())
        views.infoRow(
            getString(R.string.diagnostics_steps),
            settings?.steps?.toString() ?: getString(R.string.diagnostics_default),
        )
        val enabledTools = PhoneAction.entries.count { ActionSettings.isToolEnabled(this, it.id) }
        views.infoRow(
            getString(R.string.diagnostics_tools),
            getString(R.string.diagnostics_tools_value, enabledTools, PhoneAction.entries.size),
        )

        views.section(getString(R.string.section_capabilities))
        for (line in capabilityLines()) views.infoRow(line.label, line.value)

        views.section(getString(R.string.section_reliability_status))
        for (line in reliabilityLines()) views.infoRow(line.label, line.value)
        views.infoRow(getString(R.string.diagnostics_self_test), selfTestDisplay())

        views.section(getString(R.string.section_events))
        val events = EventLog.recent(this, 20)
        if (events.isEmpty()) {
            views.paragraph(getString(R.string.diagnostics_events_empty))
        } else {
            for (event in events) {
                views.infoRow(eventTime.format(Date(event.at)), event.message)
            }
        }
    }

    private fun healthSubtitle(): String {
        val probe = health
        return when {
            healthLoading -> getString(R.string.diagnostics_health_checking)
            probe != null -> getString(
                R.string.diagnostics_health_ok,
                probe.latencyMs,
            ) + "\n" + getString(
                R.string.diagnostics_health_flags,
                yesNo(probe.snapshot.opencode),
                yesNo(probe.snapshot.events),
                yesNo(probe.snapshot.tools),
            ) + "\n" + getString(
                R.string.diagnostics_health_extra,
                probe.snapshot.version.ifBlank { getString(R.string.diagnostics_not_reported) },
                yesNo(probe.snapshot.phone),
                yesNo(probe.snapshot.workspace),
            )
            else -> getString(
                R.string.diagnostics_health_failed,
                healthError ?: getString(R.string.diagnostics_not_checked),
            )
        }
    }

    private fun modelText(): String {
        val model = settings?.effectiveModel ?: settings?.model
        return when {
            model != null -> "${model.id} · ${model.providerID}"
            settingsLoading -> getString(R.string.diagnostics_health_checking)
            settingsError != null -> getString(
                R.string.diagnostics_unavailable,
                settingsError,
            )
            else -> getString(R.string.diagnostics_not_reported)
        }
    }

    private fun capabilityLines(): List<DiagnosticLine> = listOf(
        DiagnosticLine(
            getString(R.string.diagnostics_notification_access),
            grantedText(CapabilityState.notificationAccess(this)),
        ),
        DiagnosticLine(
            getString(R.string.diagnostics_dnd_access),
            grantedText(CapabilityState.dndAccess(this)),
        ),
        DiagnosticLine(
            getString(R.string.diagnostics_exact_alarms),
            grantedText(CapabilityState.exactAlarmsAllowed(this)),
        ),
        DiagnosticLine(
            getString(R.string.diagnostics_battery_optimization),
            getString(
                if (CapabilityState.batteryOptimizationIgnored(this)) {
                    R.string.diagnostics_battery_exempt
                } else {
                    R.string.diagnostics_battery_optimized
                },
            ),
        ),
        DiagnosticLine(
            getString(R.string.diagnostics_full_screen_intent),
            grantedText(CapabilityState.fullScreenIntentAccess(this)),
        ),
        DiagnosticLine(
            getString(R.string.diagnostics_contacts_call),
            grantedText(
                CapabilityState.contactsGranted(this) && CapabilityState.callGranted(this),
            ),
        ),
        DiagnosticLine(
            getString(R.string.diagnostics_location),
            grantedText(CapabilityState.locationGranted(this)),
        ),
        DiagnosticLine(
            getString(R.string.diagnostics_calendar),
            grantedText(CapabilityState.calendarGranted(this)),
        ),
        DiagnosticLine(
            getString(R.string.diagnostics_sms),
            grantedText(CapabilityState.smsGranted(this)),
        ),
    )

    private fun reliabilityLines(): List<DiagnosticLine> {
        val guide = autostartGuide(android.os.Build.MANUFACTURER.orEmpty())
        return listOf(
            DiagnosticLine(
                getString(R.string.reliability_battery_title),
                getString(
                    if (CapabilityState.batteryOptimizationIgnored(this)) {
                        R.string.diagnostics_battery_exempt
                    } else {
                        R.string.diagnostics_battery_optimized
                    },
                ),
            ),
            DiagnosticLine(
                getString(R.string.reliability_autostart_title),
                getString(R.string.diagnostics_state_manual) + " · " + guide.label,
            ),
            DiagnosticLine(
                getString(R.string.reliability_notifications_title),
                grantedText(CapabilityState.notificationsEnabled(this)),
            ),
            DiagnosticLine(
                getString(R.string.reliability_exact_alarms_title),
                grantedText(CapabilityState.exactAlarmsAllowed(this)),
            ),
        )
    }

    private fun selfTestDisplay(): String {
        val record = SelfTestStore(this).load()
        val deliveredAt = selfTestDeliveredAt(record, EventLog.recent(this, 100))
        val state = selfTestState(record, deliveredAt, System.currentTimeMillis())
        return when (state) {
            SelfTestState.NONE -> getString(R.string.reliability_self_test_none)
            SelfTestState.WAITING -> getString(R.string.reliability_self_test_waiting)
            SelfTestState.DELIVERED -> getString(
                R.string.reliability_self_test_delivered,
                eventTime.format(Date(deliveredAt ?: 0L)),
            )
            SelfTestState.MISSED -> getString(
                R.string.reliability_self_test_missed,
                eventTime.format(Date(record?.scheduledAt ?: 0L)),
            )
        }
    }

    private fun grantedText(granted: Boolean): String = getString(
        if (granted) R.string.diagnostics_state_granted else R.string.diagnostics_state_missing,
    )

    private fun yesNo(value: Boolean): String = getString(
        if (value) R.string.diagnostics_yes else R.string.diagnostics_no,
    )

    // ---------------------------------------------------------------- copy report

    private fun copyReport() {
        val text = formatDiagnosticsReport(buildReport()) { reportTime.format(Date(it)) }
        val clipboard = getSystemService(ClipboardManager::class.java)
        clipboard?.setPrimaryClip(ClipData.newPlainText(getString(R.string.diagnostics_title), text))
        Toast.makeText(this, getString(R.string.diagnostics_copied), Toast.LENGTH_SHORT).show()
    }

    private fun buildReport(): DiagnosticsReport {
        val config = BackendConfig(this)
        val pairing = config.pairing
        val connection = config.connection
        val notPaired = getString(R.string.diagnostics_not_paired)
        val model = settings?.effectiveModel ?: settings?.model
        val record = SelfTestStore(this).load()
        val deliveredAt = selfTestDeliveredAt(record, EventLog.recent(this, 100))
        val selfTest = selfTestText(
            selfTestState(record, deliveredAt, System.currentTimeMillis()),
            record?.scheduledAt,
            deliveredAt,
        ) { reportTime.format(Date(it)) }
        return DiagnosticsReport(
            generatedAt = System.currentTimeMillis(),
            serverName = pairing?.serverName ?: notPaired,
            backendUrl = connection.url.ifBlank { notPaired },
            device = pairing?.let { state ->
                listOfNotNull(
                    state.deviceName.ifBlank { "This phone" },
                    state.deviceId.takeIf { it.isNotBlank() && it != "legacy" },
                ).joinToString(" · ")
            } ?: notPaired,
            health = health,
            healthError = healthError
                ?: if (healthLoading) getString(R.string.diagnostics_health_checking) else null,
            model = model?.id ?: settingsError?.let { getString(R.string.diagnostics_unavailable, it) },
            provider = model?.providerID,
            steps = settings?.steps,
            capabilities = capabilityLines(),
            toolsEnabled = PhoneAction.entries.count { ActionSettings.isToolEnabled(this, it.id) },
            toolsTotal = PhoneAction.entries.size,
            reliability = reliabilityLines(),
            selfTest = selfTest,
            events = EventLog.recent(this, 20).map { DiagnosticEvent(it.at, it.message) },
        )
    }
}
