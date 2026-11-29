package dev.jude.assistant

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import dev.jude.assistant.databinding.ActivityActionPermissionsBinding
import rikka.shizuku.Shizuku
import java.util.Locale

/** What the agent may do on the phone: controls, system grants, tools, and blocked apps. */
class ActionPermissionsActivity : JudeActivity() {

    private lateinit var binding: ActivityActionPermissionsBinding
    private lateinit var views: SettingsViews

    /** After one runtime request a permanent denial needs the system settings path instead. */
    private var locationAsked = false

    /** True while the runtime dialog was launched for the calendar row, so a denial can explain. */
    private var calendarRequest = false

    /** True while the dialog was launched for the calendar-changes row. */
    private var calendarWriteRequest = false

    private data class AppLabel(val label: String, val packageName: String)

    private val permissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        // The rows read the real grant state, so a rebuild is enough.
        val deniedCalendar = calendarRequest
        val deniedCalendarWrite = calendarWriteRequest
        calendarRequest = false
        calendarWriteRequest = false
        buildContent()
        if (deniedCalendar && !CapabilityState.calendarGranted(this)) showCalendarSettingsHelp()
        if (deniedCalendarWrite && !CapabilityState.calendarWriteGranted(this)) {
            showCalendarWriteSettingsHelp()
        }
    }

    /** Result of the Shizuku authorization dialog: only then can the grant command run. */
    private val shizukuPermission = Shizuku.OnRequestPermissionResultListener { requestCode, result ->
        if (requestCode != ShizukuAccess.REQUEST_CODE) return@OnRequestPermissionResultListener
        if (result == PackageManager.PERMISSION_GRANTED) {
            grantSmsViaShizuku()
        } else {
            Toast.makeText(
                this,
                getString(R.string.toast_shizuku_denied),
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)
        binding = ActivityActionPermissionsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        views = SettingsViews(
            this,
            binding.root,
            binding.header,
            binding.title,
            binding.back,
            binding.content,
        )
        Shizuku.addRequestPermissionResultListener(shizukuPermission)
    }

    override fun onDestroy() {
        Shizuku.removeRequestPermissionResultListener(shizukuPermission)
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        // Access grants change in system Settings, outside this screen.
        buildContent()
        if (CapabilityState.notificationAccess(this) && !JudeNotificationListener.connected()) {
            JudeNotificationListener.rebind(this)
        }
    }

    private fun buildContent() {
        binding.content.removeAllViews()

        views.section(getString(R.string.section_control))
        views.switchRow(
            getString(R.string.actions_allow_title),
            getString(R.string.actions_allow_subtitle),
            ActionSettings.actionsEnabled(this),
        ) { enabled ->
            ActionSettings.setActionsEnabled(this, enabled)
            if (enabled && backendConfigured()) {
                DeviceBridgeService.start(this)
            } else if (!enabled) {
                DeviceBridgeService.stop(this)
            }
        }
        views.switchRow(
            getString(R.string.actions_background_title),
            getString(R.string.actions_background_subtitle),
            ActionSettings.backgroundEnabled(this),
        ) { enabled ->
            ActionSettings.setBackgroundEnabled(this, enabled)
            if (enabled && backendConfigured()) {
                DeviceBridgeService.start(this)
            } else if (!enabled && !AppVisibility.visible) {
                DeviceBridgeService.stop(this)
            }
        }

        views.section(getString(R.string.section_access))
        views.buttonRow(
            getString(R.string.access_notifications_title),
            accessSummary(
                granted = CapabilityState.notificationAccess(this),
                grantedText = getString(R.string.access_notifications_granted),
                missingText = getString(R.string.access_notifications_missing),
            ),
        ) { openSystemSettings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS) }
        views.buttonRow(
            getString(R.string.access_dnd_title),
            accessSummary(
                granted = CapabilityState.dndAccess(this),
                grantedText = getString(R.string.access_dnd_granted),
                missingText = getString(R.string.access_dnd_missing),
            ),
        ) { openSystemSettings(CapabilityState.dndAccessIntent(this)) }
        views.buttonRow(
            "Full-screen alarms",
            accessSummary(
                granted = CapabilityState.fullScreenIntentAccess(this),
                grantedText = "Fired alarms can open over the lock screen.",
                missingText = "Tap to allow full-screen alarms. Without it they stay a notification.",
            ),
        ) { openSystemSettings(CapabilityState.fullScreenIntentAccessIntent(this)) }
        views.buttonRow(
            getString(R.string.access_contacts_title),
            contactsPhoneSummary(),
        ) { requestContactsAndPhone() }
        views.buttonRow(
            "Location",
            locationSummary(),
        ) { openLocationAccess() }
        views.buttonRow(
            getString(R.string.access_calendar_read_title),
            accessSummary(
                granted = CapabilityState.calendarGranted(this),
                grantedText = getString(R.string.access_calendar_read_granted),
                missingText = getString(R.string.access_calendar_read_missing),
            ),
        ) { requestCalendarAccess() }
        views.buttonRow(
            getString(R.string.access_calendar_write_title),
            accessSummary(
                granted = CapabilityState.calendarWriteGranted(this),
                grantedText = getString(R.string.access_calendar_write_granted),
                missingText = getString(R.string.access_calendar_write_missing),
            ),
        ) { requestCalendarWriteAccess() }
        views.buttonRow(
            getString(R.string.access_sms_title),
            accessSummary(
                granted = CapabilityState.smsGranted(this),
                grantedText = getString(R.string.access_sms_granted),
                missingText = getString(R.string.access_sms_missing),
            ),
        ) { requestSmsAccess() }

        views.section(getString(R.string.section_tools))
        for (action in PhoneAction.entries) {
            views.switchRow(
                action.settingsLabel,
                action.description,
                ActionSettings.isToolEnabled(this, action.id),
            ) { enabled -> ActionSettings.setToolEnabled(this, action.id, enabled) }
        }

        views.section(getString(R.string.section_apps))
        views.buttonRow(
            getString(R.string.apps_blocked_title),
            blockedSummary(),
        ) { showBlockedApps() }
    }

    private fun blockedSummary(): String {
        val blocked = ActionSettings.blockedPackages(this).size
        return if (blocked == 0) {
            getString(R.string.apps_blocked_none)
        } else {
            resources.getQuantityString(R.plurals.apps_blocked_count, blocked, blocked)
        }
    }

    private fun showBlockedApps() {
        val apps = launcherApps()
        if (apps.isEmpty()) {
            Toast.makeText(
                this,
                getString(R.string.toast_no_launchable_apps),
                Toast.LENGTH_SHORT,
            ).show()
            return
        }
        val blocked = ActionSettings.blockedPackages(this)
        val labels = apps.map { "${it.label}  (${it.packageName})" }.toTypedArray()
        val checked = apps.map { blocked.contains(it.packageName) }.toBooleanArray()

        AlertDialog.Builder(this)
            .setTitle(R.string.apps_blocked_title)
            .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                checked[which] = isChecked
            }
            .setPositiveButton(R.string.save) { _, _ ->
                ActionSettings.setBlockedPackages(
                    this,
                    apps.filterIndexed { index, _ -> checked[index] }
                        .map { it.packageName }
                        .toSet(),
                )
                buildContent()
            }
            .setNegativeButton(R.string.confirmation_cancel, null)
            .show()
            .also { judeSkin.applyDialog(it) }
    }

    private fun launcherApps(): List<AppLabel> {
        val pm = packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return try {
            pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
                .mapNotNull { info ->
                    val activityInfo = info.activityInfo ?: return@mapNotNull null
                    AppLabel(
                        label = info.loadLabel(pm).toString(),
                        packageName = activityInfo.packageName,
                    )
                }
                .distinctBy { it.packageName }
                .sortedBy { it.label.lowercase(Locale.getDefault()) }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun accessSummary(granted: Boolean, grantedText: String, missingText: String): String =
        if (granted) {
            getString(R.string.access_granted, grantedText)
        } else {
            getString(R.string.access_missing, missingText)
        }

    private fun contactsPhoneSummary(): String {
        val contacts = CapabilityState.contactsGranted(this)
        val calls = CapabilityState.callGranted(this)
        val state = getString(
            when {
                contacts && calls -> R.string.access_state_granted
                !contacts && !calls -> R.string.access_state_missing
                else -> R.string.access_state_partial
            },
        )
        val detail = buildList {
            add(
                getString(
                    if (contacts) R.string.access_contacts_allowed else R.string.access_contacts_missing,
                ),
            )
            add(
                getString(
                    if (calls) R.string.access_calls_allowed else R.string.access_calls_missing,
                ),
            )
        }.joinToString(" · ")
        val hint = getString(
            if (contacts && calls) {
                R.string.access_contacts_hint_granted
            } else {
                R.string.access_contacts_hint_missing
            },
        )
        return getString(R.string.access_contacts_summary, state, detail, hint)
    }

    private fun requestContactsAndPhone() {
        val missing = buildList {
            if (!CapabilityState.contactsGranted(this@ActionPermissionsActivity)) {
                add(Manifest.permission.READ_CONTACTS)
            }
            if (!CapabilityState.callGranted(this@ActionPermissionsActivity)) {
                add(Manifest.permission.CALL_PHONE)
            }
        }
        if (missing.isEmpty()) {
            Toast.makeText(
                this,
                getString(R.string.toast_contacts_already_granted),
                Toast.LENGTH_SHORT,
            ).show()
            return
        }
        permissionsLauncher.launch(missing.toTypedArray())
    }

    private fun locationSummary(): String {
        val granted = CapabilityState.locationGranted(this)
        val precise = CapabilityState.fineLocationGranted(this)
        return accessSummary(
            granted = granted,
            grantedText = if (precise) {
                "Jude can report your coordinates and street address when you ask."
            } else {
                "Jude has approximate location only. Tap to allow precise location, or open app settings."
            },
            missingText = "Tap to allow location. If no prompt appears, grant it in app settings.",
        )
    }

    private fun openLocationAccess() {
        val precise = CapabilityState.fineLocationGranted(this)
        if (precise && CapabilityState.coarseLocationGranted(this)) {
            openSystemSettings(CapabilityState.appSettingsIntent(this))
            return
        }
        val canAsk = shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION) ||
            shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_COARSE_LOCATION)
        if (!locationAsked || canAsk) {
            locationAsked = true
            permissionsLauncher.launch(
                arrayOf(
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                    Manifest.permission.ACCESS_FINE_LOCATION,
                ),
            )
        } else {
            // Android no longer shows a dialog after a permanent denial; settings still can grant it.
            openSystemSettings(CapabilityState.appSettingsIntent(this))
        }
    }

    private fun requestCalendarAccess() {
        if (CapabilityState.calendarGranted(this)) {
            Toast.makeText(this, "Calendar access is already granted.", Toast.LENGTH_SHORT).show()
            return
        }
        calendarRequest = true
        permissionsLauncher.launch(arrayOf(Manifest.permission.READ_CALENDAR))
    }

    /** After a denial Android may not show the dialog again; settings is the only path back. */
    private fun showCalendarSettingsHelp() {
        AlertDialog.Builder(this)
            .setTitle("Calendar access")
            .setMessage(
                "Android did not grant calendar access. Allow Calendar for Jude in app settings, " +
                    "then come back to this screen.",
            )
            .setPositiveButton("App settings") { _, _ ->
                openSystemSettings(CapabilityState.appSettingsIntent(this))
            }
            .setNegativeButton("Close", null)
            .show()
            .also { judeSkin.applyDialog(it) }
    }

    /**
     * The write grant is separate and never requested silently: the row explains it, and only a
     * tap opens the dialog. A read grant is asked for at the same time so one dialog covers both.
     */
    private fun requestCalendarWriteAccess() {
        if (CapabilityState.calendarWriteGranted(this)) {
            Toast.makeText(
                this,
                getString(R.string.access_calendar_write_already_granted),
                Toast.LENGTH_SHORT,
            ).show()
            return
        }
        val missing = buildList {
            if (!CapabilityState.calendarGranted(this@ActionPermissionsActivity)) {
                add(Manifest.permission.READ_CALENDAR)
            }
            add(Manifest.permission.WRITE_CALENDAR)
        }
        calendarWriteRequest = true
        permissionsLauncher.launch(missing.toTypedArray())
    }

    private fun showCalendarWriteSettingsHelp() {
        AlertDialog.Builder(this)
            .setTitle(R.string.access_calendar_write_help_title)
            .setMessage(R.string.access_calendar_write_help_message)
            .setPositiveButton(R.string.access_calendar_app_settings) { _, _ ->
                openSystemSettings(CapabilityState.appSettingsIntent(this))
            }
            .setNegativeButton(R.string.close, null)
            .show()
            .also { judeSkin.applyDialog(it) }
    }

    private fun requestSmsAccess() {
        if (CapabilityState.smsGranted(this)) {
            Toast.makeText(
                this,
                getString(R.string.toast_sms_already_granted),
                Toast.LENGTH_SHORT,
            ).show()
            return
        }
        when {
            !ShizukuAccess.installed(this) ->
                showSmsSetupHelp(getString(R.string.sms_shizuku_missing))
            !ShizukuAccess.running() ->
                showSmsSetupHelp(getString(R.string.sms_shizuku_not_running))
            !ShizukuAccess.authorized() -> ShizukuAccess.requestPermission()
            else -> grantSmsViaShizuku()
        }
    }

    private fun grantSmsViaShizuku() {
        Toast.makeText(
            this,
            getString(R.string.toast_sms_granting),
            Toast.LENGTH_SHORT,
        ).show()
        Thread {
            val error = ShizukuAccess.grantReadSms(packageName)
            runOnUiThread {
                if (CapabilityState.smsGranted(this)) {
                    Toast.makeText(
                        this,
                        getString(R.string.toast_sms_granted),
                        Toast.LENGTH_SHORT,
                    ).show()
                    buildContent()
                } else {
                    showSmsSetupHelp(
                        getString(
                            R.string.sms_grant_failed,
                            error ?: getString(R.string.sms_permission_not_granted),
                        ),
                    )
                }
            }
        }.start()
    }

    /** Restricted permission: there is no runtime dialog on most builds, so spell out the grants. */
    private fun showSmsSetupHelp(reason: String) {
        val adb = ShizukuAccess.adbCommand(packageName)
        AlertDialog.Builder(this)
            .setTitle(R.string.access_sms_title)
            .setMessage(getString(R.string.sms_setup_message, reason, adb))
            .setPositiveButton(R.string.sms_copy_command) { _, _ ->
                val clipboard = getSystemService(ClipboardManager::class.java)
                clipboard?.setPrimaryClip(
                    ClipData.newPlainText(getString(R.string.access_sms_title), adb),
                )
                Toast.makeText(
                    this,
                    getString(R.string.toast_command_copied),
                    Toast.LENGTH_SHORT,
                ).show()
            }
            .apply {
                if (ShizukuAccess.installed(this@ActionPermissionsActivity) && !ShizukuAccess.running()) {
                    setNeutralButton(R.string.sms_open_shizuku) { _, _ ->
                        packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                            ?.let { startActivity(it) }
                    }
                }
            }
            .setNegativeButton(R.string.close, null)
            .show()
            .also { judeSkin.applyDialog(it) }
    }

    private fun openSystemSettings(action: String) {
        openSystemSettings(Intent(action))
    }

    private fun openSystemSettings(intent: Intent) {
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

    private fun backendConfigured(): Boolean = BackendConfig(this).isConfigured
}

