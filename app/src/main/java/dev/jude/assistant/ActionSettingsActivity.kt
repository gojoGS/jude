package dev.jude.assistant

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.updatePadding
import com.google.android.material.switchmaterial.SwitchMaterial
import dev.jude.assistant.databinding.ActivityActionSettingsBinding
import java.util.Locale

/** Product settings for what the agent may do on the phone. */
class ActionSettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityActionSettingsBinding

    private data class AppLabel(val label: String, val packageName: String)

    private val permissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        // The rows read the real grant state, so a rebuild is enough.
        buildContent()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)
        binding = ActivityActionSettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.root.setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            binding.header.updatePadding(top = bars.top + dp(10))
            insets
        }
        binding.root.requestApplyInsets()

        binding.title.typeface = resources.getFont(R.font.poppins_bold)
        binding.back.setOnClickListener { finish() }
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
        val content = binding.content
        content.removeAllViews()

        addSection("SPOTIFY")
        addButtonRow("Spotify", spotifySummary()) { showSpotifySetup() }
        if (SpotifyAuth.configured()) {
            if (SpotifyAuth.isConnected(this)) {
                addButtonRow(
                    "Disconnect Spotify",
                    "Forget the Spotify tokens stored on this phone.",
                ) { disconnectSpotify() }
            } else {
                addButtonRow(
                    "Connect Spotify",
                    "Opens Spotify's sign-in page in your browser. Jude never sees your password.",
                ) { connectSpotify() }
            }
        } else {
            addSpotifySetup()
        }

        addSection("CONTROL")
        addSwitchRow(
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
        addSwitchRow(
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

        addSection("ACCESS")
        addButtonRow(
            "Notification access",
            accessSummary(
                granted = CapabilityState.notificationAccess(this),
                grantedText = "Jude can read notifications, dismiss them, and control media.",
                missingText = "Tap to enable Jude in system notification access.",
            ),
        ) { openSystemSettings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS) }
        addButtonRow(
            "Do Not Disturb access",
            accessSummary(
                granted = CapabilityState.dndAccess(this),
                grantedText = "Jude can read and change the Do Not Disturb mode.",
                missingText = "Tap to allow Jude to change Do Not Disturb.",
            ),
        ) { openSystemSettings(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS) }
        addButtonRow(
            "Contacts and phone",
            contactsPhoneSummary(),
        ) { requestContactsAndPhone() }

        addSection("TOOLS")
        val descriptions = mapOf(
            "set_timer" to "Countdowns, with a notification when they finish.",
            "set_alarm" to "One-time or repeating alarms.",
            "control_torch" to "Turn the flashlight on or off.",
            "set_volume" to "Media, ring, alarm, and notification volume.",
            "open_app" to "Launch installed apps (Jude must be visible).",
            "open_url" to "Open http or https links (Jude must be visible).",
            "device_status" to "Battery, network, volume, DND, screen state.",
            "list_reminders" to "Read the timers and alarms Jude scheduled.",
            "cancel_reminder" to "Cancel a scheduled timer or alarm.",
            "list_notifications" to "Read active notifications. Needs notification access.",
            "dismiss_notification" to "Dismiss a clearable notification. Needs notification access.",
            "media_status" to "See what is playing and which controls it offers.",
            "media_control" to "Play, pause, skip, or stop the current media session.",
            "set_dnd" to "Change Do Not Disturb. Asks before changing it.",
            "search_contacts" to "Look up names, phone numbers, and email addresses.",
            "call_contact" to "Place a call after you approve it.",
            "compose_sms" to "Open a prefilled message. Never sends it.",
            "compose_email" to "Open a prefilled email. Never sends it.",
            "open_maps" to "Open a map search (Jude must be visible).",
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
            addSwitchRow(
                label,
                descriptions[tool] ?: "",
                ActionSettings.isToolEnabled(this, tool),
            ) { enabled -> ActionSettings.setToolEnabled(this, tool, enabled) }
        }

        addSection("HISTORY")
        addButtonRow("Action history", historySummary()) {
            startActivity(Intent(this, ActionHistoryActivity::class.java))
        }

        addSection("APPS")
        addButtonRow(
            "Blocked apps",
            blockedSummary(),
        ) { showBlockedApps() }
    }

    private fun addSection(title: String) {
        val label = TextView(this).apply {
            text = title
            setTextColor(getColor(R.color.text_muted))
            textSize = 10f
            letterSpacing = 0.16f
            typeface = resources.getFont(R.font.poppins_semibold)
            setPadding(0, dp(24), 0, dp(6))
        }
        binding.content.addView(label)
    }

    private fun addSwitchRow(
        title: String,
        subtitle: String,
        checked: Boolean,
        onChange: (Boolean) -> Unit,
    ) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(10))
        }
        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        texts.addView(titleView(title))
        if (subtitle.isNotEmpty()) texts.addView(subtitleView(subtitle))
        row.addView(texts)

        val toggle = SwitchMaterial(this).apply {
            isChecked = checked
            setOnCheckedChangeListener { _, value -> onChange(value) }
        }
        row.addView(toggle)
        binding.content.addView(row)
    }

    private fun addButtonRow(title: String, subtitle: String, onClick: () -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(12), 0, dp(12))
            isClickable = true
            isFocusable = true
        }
        val selectable = TypedValue()
        if (theme.resolveAttribute(android.R.attr.selectableItemBackground, selectable, true)) {
            row.setBackgroundResource(selectable.resourceId)
        }
        row.addView(titleView(title))
        val sub = subtitleView(subtitle)
        row.addView(sub)
        row.setOnClickListener { onClick() }
        binding.content.addView(row)
    }

    private fun titleView(text: String): TextView = TextView(this).apply {
        this.text = text
        setTextColor(getColor(R.color.text_primary))
        textSize = 15f
        typeface = resources.getFont(R.font.poppins_medium)
    }

    private fun subtitleView(text: String): TextView = TextView(this).apply {
        this.text = text
        setTextColor(getColor(R.color.text_secondary))
        textSize = 12f
        setPadding(0, dp(2), dp(12), 0)
        typeface = resources.getFont(R.font.poppins_regular)
    }

    private fun historySummary(): String {
        val count = EventLog.actionHistory(this).size
        return if (count == 0) {
            "No actions yet. Every phone action will be listed here."
        } else {
            "The last $count ${if (count == 1) "action" else "actions"} Jude took on this phone."
        }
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
            if (!CapabilityState.contactsGranted(this@ActionSettingsActivity)) {
                add(Manifest.permission.READ_CONTACTS)
            }
            if (!CapabilityState.callGranted(this@ActionSettingsActivity)) {
                add(Manifest.permission.CALL_PHONE)
            }
        }
        if (missing.isEmpty()) {
            Toast.makeText(this, "Contacts and phone access are already granted.", Toast.LENGTH_SHORT).show()
            return
        }
        permissionsLauncher.launch(missing.toTypedArray())
    }

    private fun openSystemSettings(action: String) {
        try {
            startActivity(Intent(action))
        } catch (e: Exception) {
            Toast.makeText(this, "This Android build has no screen for that setting.", Toast.LENGTH_SHORT).show()
        }
    }

    // ----------------------------------------------------------------- spotify

    private fun spotifySummary(): String {
        if (!SpotifyAuth.configured()) {
            return "NOT CONFIGURED · No spotify.clientId in local.properties. Tap for setup steps."
        }
        return if (SpotifyAuth.isConnected(this)) {
            "CONNECTED · Search, playback, and the current track."
        } else {
            "NOT CONNECTED · Tap Connect Spotify to sign in."
        }
    }

    private fun addSpotifySetup() {
        val view = TextView(this).apply {
            text = spotifySetupText()
            setTextColor(getColor(R.color.text_secondary))
            textSize = 12f
            setLineSpacing(dp(3).toFloat(), 1.15f)
            typeface = resources.getFont(R.font.poppins_regular)
        }
        binding.content.addView(view)
    }

    private fun spotifySetupText(): String = buildString {
        append("To connect Spotify:\n")
        append("1. Open developer.spotify.com/dashboard and log in.\n")
        append("2. Create an app; the name and description can be anything.\n")
        append("3. Add this exact redirect URI: jude://spotify-callback\n")
        append("4. Copy the app's Client ID.\n")
        append("5. Add spotify.clientId=<client id> to local.properties and rebuild Jude.\n")
        append("\nPlayback control needs Spotify Premium. Without a client ID, Spotify search ")
        append("still opens the installed Spotify app.")
    }

    private fun showSpotifySetup() {
        val message = when {
            !SpotifyAuth.configured() -> spotifySetupText()
            SpotifyAuth.isConnected(this) ->
                "Spotify is connected. Jude can search, start, pause, and skip playback, and read " +
                    "the current track. Tap Disconnect to forget the stored tokens."
            else ->
                "The client ID is configured. Tap Connect Spotify and approve access in the " +
                    "browser. The redirect returns to Jude automatically."
        }
        AlertDialog.Builder(this)
            .setTitle("Spotify")
            .setMessage(message)
            .setPositiveButton("Close", null)
            .show()
    }

    private fun connectSpotify() {
        try {
            startActivity(SpotifyAuth.authIntent(this))
        } catch (e: SpotifyAuthException) {
            Toast.makeText(this, e.message, Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "No browser is available to open Spotify sign-in.", Toast.LENGTH_LONG).show()
        }
    }

    private fun disconnectSpotify() {
        SpotifyAuth.disconnect(this)
        Toast.makeText(this, "Spotify disconnected.", Toast.LENGTH_SHORT).show()
        buildContent()
    }

    private fun backendConfigured(): Boolean =
        BuildConfig.BACKEND_URL.isNotBlank() && BuildConfig.BACKEND_TOKEN.isNotBlank()

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
