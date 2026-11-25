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

    private data class AppLabel(val label: String, val packageName: String)

    private val permissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        // The rows read the real grant state, so a rebuild is enough.
        val deniedCalendar = calendarRequest
        calendarRequest = false
        buildContent()
        if (deniedCalendar && !CapabilityState.calendarGranted(this)) showCalendarSettingsHelp()
    }

    /** Result of the Shizuku authorization dialog: only then can the grant command run. */
    private val shizukuPermission = Shizuku.OnRequestPermissionResultListener { requestCode, result ->
        if (requestCode != ShizukuAccess.REQUEST_CODE) return@OnRequestPermissionResultListener
        if (result == PackageManager.PERMISSION_GRANTED) {
            grantSmsViaShizuku()
        } else {
            Toast.makeText(this, "Shizuku permission was denied.", Toast.LENGTH_SHORT).show()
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

        views.section("CONTROL")
        views.switchRow(
            "Allow actions",
            "When off, Jude can still talk but cannot change anything.",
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
            "Keep actions in background",
            "Keeps the bridge connected when the screen is off. Uses a low-priority notification.",
            ActionSettings.backgroundEnabled(this),
        ) { enabled ->
            ActionSettings.setBackgroundEnabled(this, enabled)
            if (enabled && backendConfigured()) {
                DeviceBridgeService.start(this)
            } else if (!enabled && !AppVisibility.visible) {
                DeviceBridgeService.stop(this)
            }
        }

        views.section("ACCESS")
        views.buttonRow(
            "Notification access",
            accessSummary(
                granted = CapabilityState.notificationAccess(this),
                grantedText = "Jude can read notifications, dismiss them, and control media.",
                missingText = "Tap to enable Jude in system notification access.",
            ),
        ) { openSystemSettings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS) }
        views.buttonRow(
            "Do Not Disturb access",
            accessSummary(
                granted = CapabilityState.dndAccess(this),
                grantedText = "Jude can read and change the Do Not Disturb mode.",
                missingText = "Tap to allow Jude to change Do Not Disturb.",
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
            "Contacts and phone",
            contactsPhoneSummary(),
        ) { requestContactsAndPhone() }
        views.buttonRow(
            "Location",
            locationSummary(),
        ) { openLocationAccess() }
        views.buttonRow(
            "Calendar",
            accessSummary(
                granted = CapabilityState.calendarGranted(this),
                grantedText = "Jude can read events from this phone's calendars. It never changes them.",
                missingText = "Tap to allow calendar access, or allow Calendar in app settings.",
            ),
        ) { requestCalendarAccess() }
        views.buttonRow(
            "SMS access",
            accessSummary(
                granted = CapabilityState.smsGranted(this),
                grantedText = "Jude can read SMS inbox history. It never sends texts.",
                missingText = "Tap to grant with Shizuku, or copy the adb command.",
            ),
        ) { requestSmsAccess() }

        views.section("TOOLS")
        val descriptions = mapOf(
            "set_timer" to "Countdowns, with a notification when they finish.",
            "set_alarm" to "One-time or repeating alarms.",
            "control_torch" to "Turn the flashlight on or off.",
            "set_volume" to "Media, ring, alarm, and notification volume.",
            "open_app" to "Launch installed apps (Jude must be visible).",
            "open_url" to "Open http or https links (Jude must be visible).",
            "take_photo" to "Open the camera and stage the photo as an unsent attachment.",
            "screenshot" to "Capture one screen frame after Android asks for consent.",
            "device_status" to "Battery, network, volume, DND, screen state.",
            "location" to "Coordinates and street address. Needs location permission.",
            "list_reminders" to "Read the timers and alarms Jude scheduled.",
            "cancel_reminder" to "Cancel a scheduled timer or alarm.",
            "list_notifications" to "Read active notifications. Needs notification access.",
            "read_sms" to "Read the SMS inbox (needs SMS access) or texts captured from notifications. Never sends.",
            "calendar_events" to "Read on-device calendar events in a time window. Needs calendar permission.",
            "dismiss_notification" to "Dismiss a clearable notification. Needs notification access.",
            "media_status" to "See what is playing and which controls it offers.",
            "media_control" to "Play, pause, skip, or stop the current media session.",
            "set_dnd" to "Change Do Not Disturb. Asks before changing it.",
            "search_contacts" to "Look up names, phone numbers, and email addresses.",
            "call_contact" to "Place a call after you approve it.",
            "compose_sms" to "Open a prefilled message. Never sends it.",
            "compose_email" to "Open a prefilled email. Never sends it.",
            "open_maps" to "Open a map search or start navigation (Jude must be visible).",
            "spotify_status" to "Check the Spotify connection and the current track.",
            "spotify_search" to "Search Spotify, or open its search screen when not connected.",
            "spotify_play" to "Start a track, album, or artist. Needs a connected Spotify account.",
            "spotify_pause" to "Pause whatever Spotify is playing.",
            "spotify_next" to "Skip to the next Spotify track.",
            "spotify_previous" to "Go back to the previous Spotify track.",
            "spotify_open" to "Open the Spotify app or a Spotify search (Jude must be visible).",
            "request_confirmation" to "Ask before sensitive actions. Never disabled by the agent.",
        )
        for ((tool, label) in ActionSettings.TOOLS) {
            views.switchRow(
                label,
                descriptions[tool] ?: "",
                ActionSettings.isToolEnabled(this, tool),
            ) { enabled -> ActionSettings.setToolEnabled(this, tool, enabled) }
        }

        views.section("APPS")
        views.buttonRow(
            "Blocked apps",
            blockedSummary(),
        ) { showBlockedApps() }
    }

    private fun blockedSummary(): String {
        val blocked = ActionSettings.blockedPackages(this).size
        return if (blocked == 0) {
            "No apps blocked. Blocked apps cannot be opened by Jude."
        } else {
            "$blocked app${if (blocked == 1) "" else "s"} blocked from opening."
        }
    }

    private fun showBlockedApps() {
        val apps = launcherApps()
        if (apps.isEmpty()) {
            Toast.makeText(this, "No launchable apps found.", Toast.LENGTH_SHORT).show()
            return
        }
        val blocked = ActionSettings.blockedPackages(this)
        val labels = apps.map { "${it.label}  (${it.packageName})" }.toTypedArray()
        val checked = apps.map { blocked.contains(it.packageName) }.toBooleanArray()

        AlertDialog.Builder(this)
            .setTitle("Blocked apps")
            .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                checked[which] = isChecked
            }
            .setPositiveButton("Save") { _, _ ->
                ActionSettings.setBlockedPackages(
                    this,
                    apps.filterIndexed { index, _ -> checked[index] }
                        .map { it.packageName }
                        .toSet(),
                )
                buildContent()
            }
            .setNegativeButton("Cancel", null)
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
        if (granted) "GRANTED · $grantedText" else "MISSING · $missingText"

    private fun contactsPhoneSummary(): String {
        val contacts = CapabilityState.contactsGranted(this)
        val calls = CapabilityState.callGranted(this)
        val state = when {
            contacts && calls -> "GRANTED"
            !contacts && !calls -> "MISSING"
            else -> "PARTIAL"
        }
        val detail = buildList {
            add(if (contacts) "contacts allowed" else "contacts missing")
            add(if (calls) "phone calls allowed" else "phone calls missing")
        }.joinToString(" · ")
        val hint = if (contacts && calls) {
            "Jude can look up contacts and place calls after you approve."
        } else {
            "Tap to allow contacts and phone calls."
        }
        return "$state · $detail. $hint"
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
            Toast.makeText(this, "Contacts and phone access are already granted.", Toast.LENGTH_SHORT).show()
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

    private fun requestSmsAccess() {
        if (CapabilityState.smsGranted(this)) {
            Toast.makeText(this, "SMS access is already granted.", Toast.LENGTH_SHORT).show()
            return
        }
        when {
            !ShizukuAccess.installed(this) ->
                showSmsSetupHelp("Shizuku is not installed. Install it from the Shizuku GitHub releases, start it with wireless debugging, then tap this row again.")
            !ShizukuAccess.running() ->
                showSmsSetupHelp("Shizuku is installed but not running. Start it from its app (wireless debugging), then tap this row again.")
            !ShizukuAccess.authorized() -> ShizukuAccess.requestPermission()
            else -> grantSmsViaShizuku()
        }
    }

    private fun grantSmsViaShizuku() {
        Toast.makeText(this, "Granting SMS access through Shizuku…", Toast.LENGTH_SHORT).show()
        Thread {
            val error = ShizukuAccess.grantReadSms(packageName)
            runOnUiThread {
                if (CapabilityState.smsGranted(this)) {
                    Toast.makeText(this, "SMS access granted.", Toast.LENGTH_SHORT).show()
                    buildContent()
                } else {
                    showSmsSetupHelp("Shizuku could not grant SMS access: ${error ?: "permission not granted"}.")
                }
            }
        }.start()
    }

    /** Restricted permission: there is no runtime dialog on most builds, so spell out the grants. */
    private fun showSmsSetupHelp(reason: String) {
        val adb = ShizukuAccess.adbCommand(packageName)
        AlertDialog.Builder(this)
            .setTitle("SMS access")
            .setMessage(
                "$reason\n\nAndroid only grants SMS inbox access to the default messaging app. " +
                    "Without it Jude sees only texts captured from notifications.\n\n" +
                    "Shizuku (no PC) or adb can grant it once:\n$adb",
            )
            .setPositiveButton("Copy command") { _, _ ->
                val clipboard = getSystemService(ClipboardManager::class.java)
                clipboard?.setPrimaryClip(ClipData.newPlainText("SMS access", adb))
                Toast.makeText(this, "Command copied.", Toast.LENGTH_SHORT).show()
            }
            .apply {
                if (ShizukuAccess.installed(this@ActionPermissionsActivity) && !ShizukuAccess.running()) {
                    setNeutralButton("Open Shizuku") { _, _ ->
                        packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
                            ?.let { startActivity(it) }
                    }
                }
            }
            .setNegativeButton("Close", null)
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
            Toast.makeText(this, "This Android build has no screen for that setting.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun backendConfigured(): Boolean =
        BuildConfig.BACKEND_URL.isNotBlank() && BuildConfig.BACKEND_TOKEN.isNotBlank()
}

