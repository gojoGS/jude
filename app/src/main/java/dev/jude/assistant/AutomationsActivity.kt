package dev.jude.assistant

import android.Manifest
import android.app.AlarmManager
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.app.NotificationManagerCompat
import com.google.android.material.switchmaterial.SwitchMaterial
import dev.jude.assistant.databinding.ActivityAutomationsBinding
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * The Proactive → Automations screen. One row per automation with the enabled switch, the trigger
 * and action in one line, and its last run; tapping the row opens the editor. All copy is in
 * strings.xml and the layout matches the other settings screens.
 */
class AutomationsActivity : JudeActivity() {

    private lateinit var binding: ActivityAutomationsBinding
    private lateinit var views: SettingsViews
    private val store by lazy { AutomationStore(this) }
    private val zone: ZoneId get() = ZoneId.systemDefault()

    /** Asked when the first notification-producing automation is saved. */
    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { buildContent() }

    /** The editor's location row: the same runtime request the Access screen makes. */
    private val locationPermission = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { buildContent() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)
        binding = ActivityAutomationsBinding.inflate(layoutInflater)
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
        armStaleCalendar()
        armStaleGeofence()
        buildContent()
    }

    /**
     * A calendar automation saved while the grant was missing has no alarm, and the grant is given
     * in Settings, not here. Re-arm those rows when this screen returns, and redraw once the engine
     * has cleared the status.
     */
    private fun armStaleCalendar() {
        if (!CapabilityState.calendarGranted(this)) return
        val engine by lazy { AutomationEngine(this) }
        for (automation in store.all()) {
            if (automation.enabled &&
                automation.trigger is AutomationTrigger.CalendarEvent &&
                automation.lastStatus == AutomationPolicy.STATUS_CALENDAR_OFF
            ) {
                engine.armCalendar(automation) { runOnUiThread { buildContent() } }
            }
        }
    }

    /**
     * A location automation saved before the location grants existed has no fence. The grants are
     * given in the system dialog or in Settings, so this screen is where the fence comes back.
     */
    private fun armStaleGeofence() {
        if (!CapabilityState.geofenceGranted(this)) return
        val engine by lazy { AutomationEngine(this) }
        for (automation in store.all()) {
            if (automation.enabled &&
                automation.trigger is AutomationTrigger.Geofence &&
                automation.lastStatus == AutomationPolicy.STATUS_LOCATION_OFF
            ) {
                engine.registerGeofence(automation) { runOnUiThread { buildContent() } }
            }
        }
    }

    private fun buildContent() {
        binding.content.removeAllViews()

        views.section(getString(R.string.automations_section_list))
        views.paragraph(getString(R.string.automations_intro))

        if (!NotificationManagerCompat.from(this).areNotificationsEnabled()) {
            views.infoRow(
                getString(R.string.reliability_notifications_title),
                getString(R.string.automations_notifications_off),
            )
        }
        val alarms = getSystemService(AlarmManager::class.java)
        if (alarms?.canScheduleExactAlarms() == false) {
            views.infoRow(
                getString(R.string.reliability_exact_alarms_title),
                getString(R.string.automations_exact_off),
            )
        }
        if (!CapabilityState.notificationAccess(this) &&
            store.all().any { it.trigger is AutomationTrigger.NotificationMatch }
        ) {
            views.infoRow(
                getString(R.string.access_notifications_title),
                getString(R.string.automations_notification_access_off),
            )
        }
        if (!CapabilityState.calendarGranted(this) &&
            store.all().any { it.trigger is AutomationTrigger.CalendarEvent }
        ) {
            views.infoRow(
                getString(R.string.automations_calendar_access_title),
                getString(R.string.automations_calendar_access_off),
            )
        }
        if (!CapabilityState.geofenceGranted(this) &&
            store.all().any { it.trigger is AutomationTrigger.Geofence }
        ) {
            views.infoRow(
                getString(R.string.automations_location_access_title),
                getString(R.string.automations_location_access_off),
            )
        }

        val automations = store.all()
        if (automations.isEmpty()) {
            views.infoRow(
                getString(R.string.automations_empty_title),
                getString(R.string.automations_empty_subtitle),
            )
        } else {
            automations.forEach { automationRow(it) }
        }
        views.buttonRow(
            getString(R.string.automations_add),
            getString(R.string.automations_add_subtitle),
        ) { showEditor(null) }
    }

    private fun automationRow(automation: Automation) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(10))
        }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            isClickable = true
            isFocusable = true
        }
        val now = System.currentTimeMillis()
        texts.addView(views.titleView(automation.title))
        texts.addView(
            views.subtitleView(
                AutomationText.summary(automation, now, zone) + " · " +
                    AutomationText.lastRun(automation, now, zone),
            ),
        )
        texts.setOnClickListener { showEditor(automation) }
        row.addView(texts)

        row.addView(
            SwitchMaterial(this).apply {
                isChecked = automation.enabled
                thumbTintList = ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(judePalette.accent, judePalette.textMuted),
                )
                trackTintList = ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(judePalette.accent, judePalette.trackOff),
                )
                setOnCheckedChangeListener { _, value -> setEnabled(automation, value) }
            },
        )
        binding.content.addView(row)
    }

    /** Pause is the enabled switch: nothing fires and no alarm stays armed. */
    private fun setEnabled(automation: Automation, enabled: Boolean) {
        val updated = automation.copy(
            enabled = enabled,
            consecutiveFailures = if (enabled) 0 else automation.consecutiveFailures,
        )
        store.update(updated)
        applyScheduling(updated)
        EventLog.add("Automation \"${updated.title}\" ${if (enabled) "resumed" else "paused"}")
        buildContent()
    }

    // ---------------------------------------------------------------- editor

    private fun showEditor(existing: Automation?) {
        var trigger: AutomationTrigger = existing?.trigger
            ?: AutomationTrigger.Time(AutomationRepeat.DAILY, hour = 7, minute = 0)
        var action: AutomationAction = existing?.action
            ?: AutomationAction.Notify("", "")
        var enabled = existing?.enabled ?: true
        val now = System.currentTimeMillis()

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), 0, dp(20), dp(4))
        }

        val titleField = editField(
            existing?.title.orEmpty(),
            getString(R.string.automations_field_name_hint),
            multiline = false,
        )
        container.addView(caption(getString(R.string.automations_field_name)))
        container.addView(titleField)

        val triggerRow = actionRow("")
        val actionRow = actionRow("")
        fun render() {
            triggerRow.text = getString(
                R.string.automations_row_trigger,
                AutomationText.trigger(trigger, now, zone),
            )
            actionRow.text = getString(R.string.automations_row_action, AutomationText.action(action))
        }
        render()
        container.addView(triggerRow)
        container.addView(actionRow)

        container.addView(
            toggleRow(getString(R.string.automations_row_enabled), enabled) { enabled = it },
        )

        if (existing != null) {
            container.addView(
                actionRow(getString(R.string.automations_run_now)).apply {
                    setOnClickListener {
                        val result = AutomationEngine(this@AutomationsActivity).runManual(existing.id)
                        Toast.makeText(
                            this@AutomationsActivity,
                            result.message,
                            Toast.LENGTH_SHORT,
                        ).show()
                        buildContent()
                    }
                },
            )
        }

        triggerRow.setOnClickListener {
            pickTrigger(trigger, existing?.id) { picked ->
                trigger = picked
                render()
            }
        }
        actionRow.setOnClickListener {
            pickAction(action) { picked ->
                action = picked
                render()
            }
        }

        val dialog = AlertDialog.Builder(this)
            .setTitle(
                if (existing == null) R.string.automations_editor_new
                else R.string.automations_editor_edit,
            )
            .setView(ScrollView(this).apply { addView(container) })
            .setPositiveButton(R.string.automations_save, null)
            .setNegativeButton(R.string.automations_cancel, null)
            .apply { if (existing != null) setNeutralButton(R.string.automations_delete, null) }
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val title = AutomationValidation.title(titleField.text.toString())
                if (title == null) {
                    Toast.makeText(
                        this,
                        getString(R.string.automations_invalid_title),
                        Toast.LENGTH_SHORT,
                    ).show()
                    return@setOnClickListener
                }
                val saved = if (existing == null) {
                    store.nextId()
                } else {
                    existing.id
                }
                val changed = existing != null &&
                    (existing.trigger != trigger || existing.action != action)
                val record = Automation(
                    id = saved,
                    title = title,
                    enabled = enabled,
                    trigger = trigger,
                    action = action,
                    lastRunAt = existing?.lastRunAt ?: 0L,
                    lastStatus = existing?.lastStatus.orEmpty(),
                    consecutiveFailures = when {
                        changed || enabled -> 0
                        else -> existing?.consecutiveFailures ?: 0
                    },
                    createdAt = existing?.createdAt ?: System.currentTimeMillis(),
                )
                val valid = AutomationValidation.validate(record, System.currentTimeMillis())
                if (valid.isFailure) {
                    Toast.makeText(
                        this,
                        valid.exceptionOrNull()?.message.orEmpty(),
                        Toast.LENGTH_SHORT,
                    ).show()
                    return@setOnClickListener
                }

                val first = existing == null
                if (first && !store.add(record)) {
                    Toast.makeText(
                        this,
                        getString(R.string.automations_limit_reached),
                        Toast.LENGTH_SHORT,
                    ).show()
                    return@setOnClickListener
                }
                if (!first) store.update(record)
                applyScheduling(record)
                if (first && record.needsNotification()) askForNotificationPermission()
                buildContent()
                dialog.dismiss()
            }
            if (existing != null) {
                dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                    dialog.dismiss()
                    confirmDelete(existing)
                }
            }
        }
        dialog.setOnDismissListener {
            titleField.clearFocus()
        }
        dialog.show()
        judeSkin.applyDialog(dialog)
    }

    private fun Automation.needsNotification(): Boolean =
        action is AutomationAction.Notify || action is AutomationAction.Prompt

    private fun askForNotificationPermission() {
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun confirmDelete(automation: Automation) {
        AlertDialog.Builder(this)
            .setTitle(R.string.automations_delete_title)
            .setMessage(getString(R.string.automations_delete_message, automation.title))
            .setPositiveButton(R.string.automations_delete) { _, _ ->
                AutomationScheduler(this).cancel(automation.id)
                GeofenceAlerts.remove(this, automation.id)
                store.remove(automation.id)
                AutomationWatcher.sync(this)
                buildContent()
            }
            .setNegativeButton(R.string.automations_cancel, null)
            .show()
            .also { judeSkin.applyDialog(it) }
    }

    // --------------------------------------------------------------- trigger

    private fun pickTrigger(
        current: AutomationTrigger,
        id: Long?,
        onPicked: (AutomationTrigger) -> Unit,
    ) {
        val labels = arrayOf(
            getString(R.string.automations_trigger_time),
            getString(R.string.automations_trigger_notification),
            getString(R.string.automations_trigger_power),
            getString(R.string.automations_trigger_wifi),
            getString(R.string.automations_trigger_calendar),
            getString(R.string.automations_trigger_manual),
            getString(R.string.automations_trigger_location),
            getString(R.string.automations_trigger_webhook),
        )
        val checked = when (current) {
            is AutomationTrigger.Time -> 0
            is AutomationTrigger.NotificationMatch -> 1
            is AutomationTrigger.Power -> 2
            is AutomationTrigger.Wifi -> 3
            is AutomationTrigger.CalendarEvent -> 4
            AutomationTrigger.Manual -> 5
            is AutomationTrigger.Geofence -> 6
            AutomationTrigger.Webhook -> 7
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.automations_pick_trigger)
            .setSingleChoiceItems(labels, checked) { picked, which ->
                picked.dismiss()
                when (which) {
                    0 -> pickTime(current as? AutomationTrigger.Time, onPicked)
                    1 -> editNotificationTrigger(
                        current as? AutomationTrigger.NotificationMatch,
                        onPicked,
                    )
                    2 -> editPowerTrigger(current as? AutomationTrigger.Power, onPicked)
                    3 -> editWifiTrigger(current as? AutomationTrigger.Wifi, onPicked)
                    4 -> editCalendarTrigger(current as? AutomationTrigger.CalendarEvent, onPicked)
                    5 -> onPicked(AutomationTrigger.Manual)
                    6 -> editGeofenceTrigger(current as? AutomationTrigger.Geofence, onPicked)
                    7 -> editWebhookTrigger(id, onPicked)
                }
            }
            .setNegativeButton(R.string.automations_cancel, null)
            .create()
        dialog.show()
        judeSkin.applyDialog(dialog)
    }

    /** The picker's explanation of the endpoint; there is nothing to configure, only to POST. */
    private fun editWebhookTrigger(id: Long?, onPicked: (AutomationTrigger) -> Unit) {
        val container = form()
        container.addView(views.subtitleView(getString(R.string.automations_webhook_hint)))
        val connection = BackendConfig(this).connection
        val endpoint = if (!connection.isConfigured) {
            getString(R.string.automations_webhook_no_backend)
        } else {
            getString(
                R.string.automations_webhook_endpoint,
                connection.url,
                id?.toString() ?: getString(R.string.automations_webhook_id_placeholder),
            )
        }
        container.addView(
            views.subtitleView(endpoint).apply {
                setPadding(0, dp(10), 0, 0)
                setTextIsSelectable(true)
            },
        )
        if (id == null && connection.isConfigured) {
            container.addView(views.subtitleView(getString(R.string.automations_webhook_id_hint)))
        }
        showForm(R.string.automations_trigger_webhook, container) {
            onPicked(AutomationTrigger.Webhook)
            true
        }
    }

    private fun pickTime(current: AutomationTrigger.Time?, onPicked: (AutomationTrigger) -> Unit) {
        val labels = arrayOf(
            getString(R.string.automations_repeat_once),
            getString(R.string.automations_repeat_daily),
            getString(R.string.automations_repeat_weekdays),
            getString(R.string.automations_repeat_weekly),
        )
        val checked = when (current?.repeat) {
            AutomationRepeat.ONCE -> 0
            AutomationRepeat.WEEKDAYS -> 2
            AutomationRepeat.WEEKLY -> 3
            else -> 1
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.automations_pick_repeat)
            .setSingleChoiceItems(labels, checked) { picked, which ->
                picked.dismiss()
                when (which) {
                    0 -> pickOnce(current, onPicked)
                    1 -> pickClock(current, AutomationRepeat.DAILY, onPicked)
                    2 -> pickClock(current, AutomationRepeat.WEEKDAYS, onPicked)
                    else -> pickWeekly(current, onPicked)
                }
            }
            .setNegativeButton(R.string.automations_cancel, null)
            .create()
        dialog.show()
        judeSkin.applyDialog(dialog)
    }

    private fun pickOnce(current: AutomationTrigger.Time?, onPicked: (AutomationTrigger) -> Unit) {
        val seed = if (current?.repeat == AutomationRepeat.ONCE && current.at > 0L) {
            Instant.ofEpochMilli(current.at).atZone(zone)
        } else {
            ZonedDateTime.now(zone).plusHours(1)
        }
        DatePickerDialog(
            this,
            { _, year, month, day ->
                val date = LocalDate.of(year, month + 1, day)
                val time = if (date == seed.toLocalDate()) seed.toLocalTime() else LocalTime.of(7, 0)
                TimePickerDialog(
                    this,
                    { _, hour, minute ->
                        val at = ZonedDateTime.of(date, LocalTime.of(hour, minute), zone)
                        if (at.toInstant().toEpochMilli() <= System.currentTimeMillis()) {
                            toast(getString(R.string.automations_future_only))
                        } else {
                            onPicked(
                                AutomationTrigger.Time(
                                    repeat = AutomationRepeat.ONCE,
                                    at = at.toInstant().toEpochMilli(),
                                    hour = hour,
                                    minute = minute,
                                ),
                            )
                        }
                    },
                    time.hour,
                    time.minute,
                    true,
                ).show()
            },
            seed.year,
            seed.monthValue - 1,
            seed.dayOfMonth,
        ).show()
    }

    private fun pickClock(
        current: AutomationTrigger.Time?,
        repeat: AutomationRepeat,
        onPicked: (AutomationTrigger) -> Unit,
    ) {
        TimePickerDialog(
            this,
            { _, hour, minute ->
                onPicked(
                    AutomationTrigger.Time(repeat = repeat, hour = hour, minute = minute),
                )
            },
            current?.hour ?: 7,
            current?.minute ?: 0,
            true,
        ).show()
    }

    private fun pickWeekly(
        current: AutomationTrigger.Time?,
        onPicked: (AutomationTrigger) -> Unit,
    ) {
        TimePickerDialog(
            this,
            { _, hour, minute ->
                pickDays(current?.days?.toSet() ?: setOf(2)) { days ->
                    if (days.isEmpty()) {
                        toast(getString(R.string.automations_pick_at_least_one_day))
                    } else {
                        onPicked(
                            AutomationTrigger.Time(
                                repeat = AutomationRepeat.WEEKLY,
                                hour = hour,
                                minute = minute,
                                days = days.sorted(),
                            ),
                        )
                    }
                }
            },
            current?.hour ?: 7,
            current?.minute ?: 0,
            true,
        ).show()
    }

    private fun pickDays(current: Set<Int>, onPicked: (Set<Int>) -> Unit) {
        val labels = arrayOf<CharSequence>(
            "Sunday",
            "Monday",
            "Tuesday",
            "Wednesday",
            "Thursday",
            "Friday",
            "Saturday",
        )
        val working = current.toMutableSet()
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.automations_pick_days)
            .setMultiChoiceItems(labels, BooleanArray(7) { (it + 1) in current }) {
                    _,
                    which,
                    checked,
                ->
                val day = which + 1
                if (checked) working.add(day) else working.remove(day)
            }
            .setPositiveButton(R.string.automations_save, null)
            .setNegativeButton(R.string.automations_cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                onPicked(working.toSet())
                dialog.dismiss()
            }
        }
        dialog.show()
        judeSkin.applyDialog(dialog)
    }

    private fun editNotificationTrigger(
        current: AutomationTrigger.NotificationMatch?,
        onPicked: (AutomationTrigger) -> Unit,
    ) {
        val container = form()
        val packageField = formField(
            container,
            getString(R.string.automations_notification_package),
            current?.packageName.orEmpty(),
            getString(R.string.automations_notification_package_hint),
            multiline = false,
        )
        val textField = formField(
            container,
            getString(R.string.automations_notification_text),
            current?.text.orEmpty(),
            "",
            multiline = false,
        )
        showForm(R.string.automations_trigger_notification, container) {
            val result = AutomationValidation.trigger(
                kind = AutomationJson.KIND_NOTIFICATION,
                packageName = packageField.text.toString(),
                text = textField.text.toString(),
            )
            val trigger = result.getOrNull()
            if (trigger == null) {
                toast(result.exceptionOrNull()?.message.orEmpty())
                false
            } else {
                onPicked(trigger)
                true
            }
        }
    }

    private fun editPowerTrigger(
        current: AutomationTrigger.Power?,
        onPicked: (AutomationTrigger) -> Unit,
    ) {
        var plugged = current?.plugged ?: true
        val container = form()
        container.addView(
            toggleRow(getString(R.string.automations_power_plugged), plugged) { plugged = it },
        )
        val threshold = formField(
            container,
            getString(R.string.automations_power_threshold),
            current?.percentAtMost?.takeIf { it > 0 }?.toString().orEmpty(),
            getString(R.string.automations_power_threshold_hint),
            multiline = false,
            numeric = true,
        )
        showForm(R.string.automations_trigger_power, container) {
            val raw = threshold.text.toString().trim()
            val percent = if (raw.isEmpty()) null else raw.toIntOrNull()
            if (raw.isNotEmpty() && percent == null) {
                toast(getString(R.string.automations_power_threshold))
                return@showForm false
            }
            val result = AutomationValidation.trigger(
                kind = AutomationJson.KIND_POWER,
                plugged = plugged,
                percentAtMost = percent,
            )
            val trigger = result.getOrNull()
            if (trigger == null) {
                toast(result.exceptionOrNull()?.message.orEmpty())
                false
            } else {
                onPicked(trigger)
                true
            }
        }
    }

    private fun editWifiTrigger(
        current: AutomationTrigger.Wifi?,
        onPicked: (AutomationTrigger) -> Unit,
    ) {
        var connected = current?.connected ?: true
        val container = form()
        val ssid = formField(
            container,
            getString(R.string.automations_wifi_ssid),
            current?.ssid.orEmpty(),
            "",
            multiline = false,
        )
        container.addView(
            toggleRow(getString(R.string.automations_wifi_connected), connected) {
                connected = it
            },
        )
        showForm(R.string.automations_trigger_wifi, container) {
            val result = AutomationValidation.trigger(
                kind = AutomationJson.KIND_WIFI,
                ssid = ssid.text.toString(),
                connected = connected,
            )
            val trigger = result.getOrNull()
            if (trigger == null) {
                toast(result.exceptionOrNull()?.message.orEmpty())
                false
            } else {
                onPicked(trigger)
                true
            }
        }
    }

    private fun editCalendarTrigger(
        current: AutomationTrigger.CalendarEvent?,
        onPicked: (AutomationTrigger) -> Unit,
    ) {
        val container = form()
        val lead = formField(
            container,
            getString(R.string.automations_calendar_lead),
            (current?.leadMinutes ?: AutomationValidation.DEFAULT_LEAD_MINUTES).toString(),
            getString(R.string.automations_calendar_lead_hint),
            multiline = false,
            numeric = true,
        )
        val text = formField(
            container,
            getString(R.string.automations_calendar_text),
            current?.text.orEmpty(),
            "",
            multiline = false,
        )
        if (!CapabilityState.calendarGranted(this)) {
            container.addView(
                views.subtitleView(getString(R.string.automations_calendar_permission)).apply {
                    setPadding(0, dp(10), 0, 0)
                },
            )
        }
        showForm(R.string.automations_trigger_calendar, container) {
            val result = AutomationValidation.trigger(
                kind = AutomationJson.KIND_CALENDAR,
                leadMinutes = lead.text.toString().trim().toIntOrNull() ?: 0,
                text = text.text.toString(),
            )
            val trigger = result.getOrNull()
            if (trigger == null) {
                toast(result.exceptionOrNull()?.message.orEmpty())
                false
            } else {
                onPicked(trigger)
                true
            }
        }
    }

    private fun editGeofenceTrigger(
        current: AutomationTrigger.Geofence?,
        onPicked: (AutomationTrigger) -> Unit,
    ) {
        var enter = current?.enter ?: true
        val container = form()
        val latitude = formField(
            container,
            getString(R.string.automations_geofence_latitude),
            current?.latitude?.toString().orEmpty(),
            getString(R.string.automations_geofence_latitude_hint),
            multiline = false,
        ).apply { inputType = DECIMAL_INPUT }
        val longitude = formField(
            container,
            getString(R.string.automations_geofence_longitude),
            current?.longitude?.toString().orEmpty(),
            getString(R.string.automations_geofence_longitude_hint),
            multiline = false,
        ).apply { inputType = DECIMAL_INPUT }
        val radius = formField(
            container,
            getString(R.string.automations_geofence_radius),
            (current?.radiusMeters ?: AutomationValidation.DEFAULT_RADIUS_METERS).toString(),
            getString(R.string.automations_geofence_radius_hint),
            multiline = false,
            numeric = true,
        )
        container.addView(
            toggleRow(getString(R.string.automations_geofence_enter), enter) { enter = it },
        )
        val label = formField(
            container,
            getString(R.string.automations_geofence_label),
            current?.label.orEmpty(),
            getString(R.string.automations_geofence_label_hint),
            multiline = false,
        )
        addLocationHint(container)
        showForm(R.string.automations_trigger_location, container) {
            val lat = latitude.text.toString().trim().toDoubleOrNull()
            if (lat == null) {
                toast(getString(R.string.automations_geofence_invalid_latitude))
                return@showForm false
            }
            val lon = longitude.text.toString().trim().toDoubleOrNull()
            if (lon == null) {
                toast(getString(R.string.automations_geofence_invalid_longitude))
                return@showForm false
            }
            val rawRadius = radius.text.toString().trim()
            val meters = if (rawRadius.isEmpty()) null else rawRadius.toIntOrNull()
            if (rawRadius.isNotEmpty() && meters == null) {
                toast(getString(R.string.automations_geofence_invalid_radius))
                return@showForm false
            }
            val result = AutomationValidation.trigger(
                kind = AutomationJson.KIND_GEOFENCE,
                latitude = lat,
                longitude = lon,
                radiusMeters = meters,
                enter = enter,
                label = label.text.toString(),
            )
            val trigger = result.getOrNull()
            if (trigger == null) {
                toast(result.exceptionOrNull()?.message.orEmpty())
                false
            } else {
                onPicked(trigger)
                true
            }
        }
    }

    /**
     * Background location is a separate grant that Android 11+ only offers from app settings, so
     * the form can ask for precise location in place and has to spell out the second step. This is
     * the same runtime request the Access screen makes; the editor never opens Settings itself.
     */
    private fun addLocationHint(container: LinearLayout) {
        val text = when {
            !CapabilityState.fineLocationGranted(this) ->
                getString(R.string.automations_geofence_permission)
            !CapabilityState.backgroundLocationGranted(this) ->
                getString(R.string.automations_geofence_background)
            else -> return
        }
        container.addView(views.subtitleView(text))
        if (!CapabilityState.fineLocationGranted(this)) {
            container.addView(
                actionRow(getString(R.string.automations_geofence_allow)).apply {
                    setOnClickListener {
                        locationPermission.launch(
                            arrayOf(
                                Manifest.permission.ACCESS_COARSE_LOCATION,
                                Manifest.permission.ACCESS_FINE_LOCATION,
                            ),
                        )
                    }
                },
            )
        }
    }

    // ---------------------------------------------------------------- action

    private fun pickAction(current: AutomationAction, onPicked: (AutomationAction) -> Unit) {
        val labels = arrayOf(
            getString(R.string.automations_action_notify),
            getString(R.string.automations_action_prompt),
            getString(R.string.automations_action_phone),
        )
        val checked = when (current) {
            is AutomationAction.Notify -> 0
            is AutomationAction.Prompt -> 1
            is AutomationAction.Phone -> 2
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.automations_pick_action)
            .setSingleChoiceItems(labels, checked) { picked, which ->
                picked.dismiss()
                when (which) {
                    0 -> editNotifyAction(current as? AutomationAction.Notify, onPicked)
                    1 -> editPromptAction(current as? AutomationAction.Prompt, onPicked)
                    else -> editPhoneAction(current as? AutomationAction.Phone, onPicked)
                }
            }
            .setNegativeButton(R.string.automations_cancel, null)
            .create()
        dialog.show()
        judeSkin.applyDialog(dialog)
    }

    private fun editNotifyAction(
        current: AutomationAction.Notify?,
        onPicked: (AutomationAction) -> Unit,
    ) {
        val container = form()
        val title = formField(
            container,
            getString(R.string.automations_notification_title),
            current?.title.orEmpty(),
            "",
            multiline = false,
        )
        val body = formField(
            container,
            getString(R.string.automations_notification_body),
            current?.body.orEmpty(),
            "",
            multiline = true,
        )
        showForm(R.string.automations_action_notify, container) {
            val result = AutomationValidation.action(
                kind = AutomationJson.ACTION_NOTIFY,
                title = title.text.toString(),
                body = body.text.toString(),
            )
            val action = result.getOrNull()
            if (action == null) {
                toast(result.exceptionOrNull()?.message.orEmpty())
                false
            } else {
                onPicked(action)
                true
            }
        }
    }

    private fun editPromptAction(
        current: AutomationAction.Prompt?,
        onPicked: (AutomationAction) -> Unit,
    ) {
        val container = form()
        val prompt = formField(
            container,
            getString(R.string.automations_prompt),
            current?.prompt.orEmpty(),
            getString(R.string.automations_prompt_hint),
            multiline = true,
        )
        showForm(R.string.automations_action_prompt, container) {
            val result = AutomationValidation.action(
                kind = AutomationJson.ACTION_PROMPT,
                prompt = prompt.text.toString(),
            )
            val action = result.getOrNull()
            if (action == null) {
                toast(result.exceptionOrNull()?.message.orEmpty())
                false
            } else {
                onPicked(action)
                true
            }
        }
    }

    private fun editPhoneAction(
        current: AutomationAction.Phone?,
        onPicked: (AutomationAction) -> Unit,
    ) {
        val tools = PhoneAction.entries.filter {
            AutomationValidation.phoneTool(it.id) != null
        }
        val labels = tools.map { "${it.id} · ${it.settingsLabel}" }.toTypedArray()
        val checked = tools.indexOfFirst { it.id == current?.tool }
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.automations_phone_tool)
            .setSingleChoiceItems(labels, checked) { picked, which ->
                picked.dismiss()
                showPhoneArgs(tools[which].id, current) { args ->
                    onPicked(AutomationAction.Phone(tool = tools[which].id, argsJson = args))
                }
            }
            .setNegativeButton(R.string.automations_cancel, null)
            .create()
        dialog.show()
        judeSkin.applyDialog(dialog)
    }

    private fun showPhoneArgs(
        tool: String,
        current: AutomationAction.Phone?,
        onPicked: (String) -> Unit,
    ) {
        val container = form()
        val existing = current?.takeIf { it.tool == tool }?.argsJson.orEmpty()
        val args = formField(
            container,
            getString(R.string.automations_phone_args),
            existing,
            getString(R.string.automations_phone_args_hint),
            multiline = true,
        )
        showForm(R.string.automations_phone_args, container) {
            val result = AutomationValidation.phoneArgs(args.text.toString())
            val normalized = result.getOrNull()
            if (normalized == null) {
                toast(result.exceptionOrNull()?.message.orEmpty())
                false
            } else {
                onPicked(normalized)
                true
            }
        }
    }

    // ----------------------------------------------------------------- views

    private fun applyScheduling(automation: Automation) {
        // A row that changed away from a location trigger must not keep its old circle.
        if (automation.trigger !is AutomationTrigger.Geofence) {
            GeofenceAlerts.remove(this, automation.id)
        }
        when {
            !automation.enabled -> {
                AutomationScheduler(this).cancel(automation.id)
                GeofenceAlerts.remove(this, automation.id)
            }
            automation.trigger is AutomationTrigger.Time ->
                AutomationScheduler(this).schedule(automation)
            automation.trigger is AutomationTrigger.CalendarEvent ->
                AutomationEngine(this).armCalendar(automation)
            automation.trigger is AutomationTrigger.Geofence ->
                AutomationEngine(this).registerGeofence(automation)
            else -> AutomationScheduler(this).cancel(automation.id)
        }
        AutomationWatcher.sync(this)
    }

    private fun form(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), 0, dp(20), dp(4))
    }

    private fun formField(
        container: LinearLayout,
        label: String,
        value: String,
        hint: String,
        multiline: Boolean,
        numeric: Boolean = false,
    ): EditText {
        container.addView(caption(label))
        val field = editField(value, hint, multiline).apply {
            if (numeric) inputType = InputType.TYPE_CLASS_NUMBER
        }
        container.addView(field)
        return field
    }

    private fun showForm(titleRes: Int, container: LinearLayout, onSave: () -> Boolean) {
        val dialog = AlertDialog.Builder(this)
            .setTitle(titleRes)
            .setView(ScrollView(this).apply { addView(container) })
            .setPositiveButton(R.string.automations_save, null)
            .setNegativeButton(R.string.automations_cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (onSave()) dialog.dismiss()
            }
        }
        dialog.show()
        judeSkin.applyDialog(dialog)
    }

    private fun caption(text: String): TextView = views.titleView(text).apply {
        textSize = 10f
        letterSpacing = 0.16f
        setTextColor(judePalette.textMuted)
        setPadding(0, dp(12), 0, dp(4))
    }

    private fun editField(value: String, hint: String, multiline: Boolean): EditText =
        EditText(this).apply {
            setText(value)
            this.hint = hint
            setTextColor(judePalette.textPrimary)
            setHintTextColor(judePalette.textMuted)
            typeface = judeType.body
            textSize = 14f
            background = judeSkin.input()
            setPadding(dp(14), dp(10), dp(14), dp(10))
            if (multiline) {
                minLines = 3
                gravity = Gravity.TOP
                inputType = InputType.TYPE_CLASS_TEXT or
                    InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                    InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            } else {
                setSingleLine()
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            }
        }

    private fun actionRow(text: String): TextView = TextView(this).apply {
        this.text = text
        setTextColor(judePalette.link)
        textSize = 14f
        typeface = judeType.bodyStrong
        setPadding(0, dp(14), 0, dp(14))
        isClickable = true
        isFocusable = true
    }

    private fun toggleRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(8))
        }
        row.addView(
            views.titleView(label).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            },
        )
        row.addView(
            SwitchMaterial(this).apply {
                isChecked = checked
                thumbTintList = ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(judePalette.accent, judePalette.textMuted),
                )
                trackTintList = ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(judePalette.accent, judePalette.trackOff),
                )
                setOnCheckedChangeListener { _, value -> onChange(value) }
            },
        )
        return row
    }

    private fun toast(message: String) {
        if (message.isBlank()) return
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private companion object {
        /** Latitude and longitude need a decimal point and a sign. */
        const val DECIMAL_INPUT = InputType.TYPE_CLASS_NUMBER or
            InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
    }
}
