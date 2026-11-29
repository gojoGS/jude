package dev.jude.assistant

import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.view.WindowInsets
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.view.updatePadding
import dev.jude.assistant.databinding.ActivityBackgroundReliabilityBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The MIUI-survival checklist. Every row reads a system API; autostart is the one state Android
 * does not expose, so it is reported as a manual check with the vendor screen and written steps.
 * The self-test uses the same [ReminderStore] and [ReminderScheduler] path as a user reminder and
 * looks for the receiver's event line when the screen returns to the foreground.
 */
class BackgroundReliabilityActivity : JudeActivity() {

    private lateinit var binding: ActivityBackgroundReliabilityBinding
    private lateinit var views: SettingsViews

    private val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)
        binding = ActivityBackgroundReliabilityBinding.inflate(layoutInflater)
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
        // Battery, notification, and alarm grants change in system Settings; re-read them here.
        render()
    }

    private fun render() {
        binding.content.removeAllViews()
        val states = listOf(
            reliabilityState(ReliabilityItem.BATTERY, CapabilityState.batteryOptimizationIgnored(this)),
            reliabilityState(ReliabilityItem.AUTOSTART, granted = false),
            reliabilityState(
                ReliabilityItem.NOTIFICATIONS,
                CapabilityState.notificationsEnabled(this),
            ),
            reliabilityState(ReliabilityItem.EXACT_ALARMS, CapabilityState.exactAlarmsAllowed(this)),
        )

        views.section(getString(R.string.reliability_checklist))
        views.paragraph(
            getString(
                R.string.settings_background_reliability_ready,
                reliabilityReadyCount(states),
            ) + " " + getString(R.string.reliability_first_run_note),
        )

        batteryRow()
        autostartRow()
        notificationsRow()
        exactAlarmsRow()

        views.section(getString(R.string.reliability_self_test_section))
        views.paragraph(getString(R.string.reliability_self_test_summary))
        val record = SelfTestStore(this).load()
        val deliveredAt = selfTestDeliveredAt(record, EventLog.recent(this, 100))
        val state = selfTestState(record, deliveredAt, System.currentTimeMillis())
        views.infoRow(getString(R.string.reliability_self_test_title), selfTestStatus(state, record, deliveredAt))
        views.buttonRow(
            getString(R.string.reliability_self_test_start),
            getString(R.string.reliability_self_test_start_subtitle),
        ) { startSelfTest() }
    }

    // ---------------------------------------------------------------- checklist

    private fun batteryRow() {
        if (CapabilityState.batteryOptimizationIgnored(this)) {
            views.infoRow(
                getString(R.string.reliability_battery_title),
                getString(R.string.reliability_battery_ready),
            )
        } else {
            views.buttonRow(
                getString(R.string.reliability_battery_title),
                getString(R.string.reliability_battery_missing),
            ) { requestBatteryExemption() }
        }
    }

    private fun autostartRow() {
        val guide = autostartGuide(android.os.Build.MANUFACTURER.orEmpty())
        views.buttonRow(
            getString(R.string.reliability_autostart_title),
            getString(R.string.reliability_autostart_manual, guide.label),
        ) { openAutostart(guide) }
    }

    private fun notificationsRow() {
        if (CapabilityState.notificationsEnabled(this)) {
            views.infoRow(
                getString(R.string.reliability_notifications_title),
                getString(R.string.reliability_notifications_ready),
            )
        } else {
            views.buttonRow(
                getString(R.string.reliability_notifications_title),
                getString(R.string.reliability_notifications_missing),
            ) { openSettings(CapabilityState.notificationSettingsIntent(this)) }
        }
    }

    private fun exactAlarmsRow() {
        if (CapabilityState.exactAlarmsAllowed(this)) {
            views.infoRow(
                getString(R.string.reliability_exact_alarms_title),
                getString(R.string.reliability_exact_alarms_ready),
            )
        } else {
            views.buttonRow(
                getString(R.string.reliability_exact_alarms_title),
                getString(R.string.reliability_exact_alarms_missing),
            ) { openSettings(CapabilityState.exactAlarmSettingsIntent(this)) }
        }
    }

    private fun requestBatteryExemption() {
        // The direct request needs REQUEST_IGNORE_BATTERY_OPTIMIZATIONS in the manifest. Some
        // vendors hide the dialog, so the full list of exempt apps is the fallback.
        try {
            startActivity(CapabilityState.batteryOptimizationRequestIntent(this))
            return
        } catch (e: Exception) {
            EventLog.add("Battery exemption request unavailable: ${e.javaClass.simpleName}")
        }
        openSettings(CapabilityState.batteryOptimizationSettingsIntent())
    }

    private fun openAutostart(guide: AutostartGuide) {
        val component = guide.component
        if (component != null) {
            val name = ComponentName.unflattenFromString(component)
            if (name != null) {
                try {
                    startActivity(Intent().setComponent(name))
                    return
                } catch (e: Exception) {
                    EventLog.add("Autostart screen unavailable: ${e.javaClass.simpleName}")
                }
            }
        }
        showAutostartSteps(guide)
    }

    private fun showAutostartSteps(guide: AutostartGuide) {
        AlertDialog.Builder(this)
            .setTitle(R.string.reliability_autostart_steps_title)
            .setMessage(guide.steps.joinToString("\n\n"))
            .setPositiveButton(R.string.reliability_autostart_open) { _, _ ->
                openSettings(CapabilityState.appSettingsIntent(this))
            }
            .setNegativeButton(R.string.close, null)
            .show()
            .also { judeSkin.applyDialog(it) }
    }

    // ------------------------------------------------------------------ self-test

    private fun selfTestStatus(
        state: SelfTestState,
        record: SelfTestRecord?,
        deliveredAt: Long?,
    ): String = when (state) {
        SelfTestState.NONE -> getString(R.string.reliability_self_test_none)
        SelfTestState.WAITING -> getString(R.string.reliability_self_test_waiting)
        SelfTestState.DELIVERED -> getString(
            R.string.reliability_self_test_delivered,
            time.format(Date(deliveredAt ?: 0L)),
        )
        SelfTestState.MISSED -> getString(
            R.string.reliability_self_test_missed,
            time.format(Date(record?.scheduledAt ?: 0L)),
        )
    }

    private fun startSelfTest() {
        val reminders = ReminderStore(this)
        val store = SelfTestStore(this)

        // A second tap replaces the earlier test instead of leaving two alarms behind.
        store.load()?.let { previous ->
            ReminderScheduler(this).cancel(previous.reminderId)
            reminders.remove(previous.reminderId)
        }

        val now = System.currentTimeMillis()
        val triggerAt = now + 60_000L
        val reminder = Reminder(
            id = reminders.nextId(),
            kind = "timer",
            triggerAt = triggerAt,
            label = "Background reliability self-test",
        )
        reminders.add(reminder)
        val scheduled = ReminderScheduler(this).schedule(reminder)
        if (!scheduled.scheduled) {
            reminders.remove(reminder.id)
            Toast.makeText(
                this,
                getString(R.string.reliability_self_test_schedule_failed),
                Toast.LENGTH_LONG,
            ).show()
            return
        }

        store.save(SelfTestRecord(reminderId = reminder.id, scheduledAt = triggerAt))
        EventLog.add("Self-test reminder scheduled: id=${reminder.id} exact=${scheduled.exact}")
        render()

        AlertDialog.Builder(this)
            .setTitle(R.string.reliability_self_test_scheduled_title)
            .setMessage(R.string.reliability_self_test_scheduled_message)
            .setPositiveButton(R.string.close, null)
            .show()
            .also { judeSkin.applyDialog(it) }
    }

    private fun openSettings(intent: Intent) {
        try {
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(
                this,
                getString(R.string.toast_no_settings_screen),
                Toast.LENGTH_SHORT,
            ).show()
        }
    }
}
