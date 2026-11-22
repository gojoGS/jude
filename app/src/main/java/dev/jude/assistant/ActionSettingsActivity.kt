package dev.jude.assistant

import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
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

        buildContent()
    }

    private fun buildContent() {
        val content = binding.content
        content.removeAllViews()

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

    private fun backendConfigured(): Boolean =
        BuildConfig.BACKEND_URL.isNotBlank() && BuildConfig.BACKEND_TOKEN.isNotBlank()

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
