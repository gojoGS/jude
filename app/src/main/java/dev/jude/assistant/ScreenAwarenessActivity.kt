package dev.jude.assistant

import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import dev.jude.assistant.databinding.ActivityScreenAwarenessBinding
import java.util.Locale

/**
 * The explanation and opt-in screen for the accessibility grant. Accessibility is a sensitive
 * system access, so it is presented as its own feature: what Jude reads, when it reads it, and what
 * it keeps (nothing). The per-app list below is an opt-out, not an allowlist.
 */
class ScreenAwarenessActivity : JudeActivity() {

    private lateinit var binding: ActivityScreenAwarenessBinding
    private lateinit var views: SettingsViews

    private data class AppLabel(val label: String, val packageName: String)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)
        binding = ActivityScreenAwarenessBinding.inflate(layoutInflater)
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
        // The grant is changed in system Settings, outside this screen.
        buildContent()
    }

    private fun buildContent() {
        binding.content.removeAllViews()

        views.section(getString(R.string.screen_awareness_section_about))
        views.paragraph(getString(R.string.screen_awareness_about))

        views.section(getString(R.string.screen_awareness_section_access))
        views.buttonRow(
            getString(R.string.screen_awareness_access_title),
            accessSummary(),
        ) { openSystemSettings(CapabilityState.accessibilitySettingsIntent()) }

        views.section(getString(R.string.screen_awareness_section_opt_in))
        views.switchRow(
            getString(R.string.screen_awareness_allow_title),
            getString(R.string.screen_awareness_allow_subtitle),
            ScreenSettings.enabled(this),
        ) { enabled ->
            ScreenSettings.setEnabled(this, enabled)
            if (enabled && !CapabilityState.accessibilityGranted(this)) {
                showAccessExplanation()
            } else {
                buildContent()
            }
        }
        views.switchRow(
            getString(R.string.screen_awareness_ask_title),
            getString(R.string.screen_awareness_ask_subtitle),
            ScreenSettings.askEveryTime(this),
        ) { ask -> ScreenSettings.setAskEveryTime(this, ask) }

        views.section(getString(R.string.screen_awareness_section_apps))
        views.buttonRow(
            getString(R.string.screen_awareness_blocked_title),
            blockedSummary(),
        ) { showBlockedApps() }

        views.section(getString(R.string.screen_awareness_section_notes))
        views.paragraph(getString(R.string.screen_awareness_note_trigger))
        views.paragraph(getString(R.string.screen_awareness_note_safe))
        views.paragraph(getString(R.string.screen_awareness_note_share))
    }

    private fun accessSummary(): String {
        val granted = CapabilityState.accessibilityGranted(this)
        return when {
            granted && ScreenReaderService.connected() ->
                getString(R.string.access_granted, getString(R.string.screen_awareness_access_granted))
            granted ->
                getString(
                    R.string.access_missing,
                    getString(R.string.screen_awareness_access_disconnected),
                )
            else ->
                getString(R.string.access_missing, getString(R.string.screen_awareness_access_missing))
        }
    }

    private fun blockedSummary(): String {
        val blocked = ScreenSettings.blockedPackages(this).size
        return if (blocked == 0) {
            getString(R.string.screen_awareness_blocked_none)
        } else {
            resources.getQuantityString(R.plurals.screen_awareness_blocked_count, blocked, blocked)
        }
    }

    private fun showAccessExplanation() {
        AlertDialog.Builder(this)
            .setTitle(R.string.screen_awareness_permission_title)
            .setMessage(R.string.screen_awareness_permission_message)
            .setPositiveButton(R.string.screen_awareness_permission_open) { _, _ ->
                openSystemSettings(CapabilityState.accessibilitySettingsIntent())
            }
            .setNegativeButton(R.string.close) { _, _ -> buildContent() }
            .setOnCancelListener { buildContent() }
            .show()
            .also { judeSkin.applyDialog(it) }
    }

    private fun showBlockedApps() {
        val apps = launcherApps()
        if (apps.isEmpty()) {
            Toast.makeText(this, getString(R.string.toast_no_launchable_apps), Toast.LENGTH_SHORT)
                .show()
            return
        }
        val blocked = ScreenSettings.blockedPackages(this)
        val labels = apps.map { "${it.label}  (${it.packageName})" }.toTypedArray()
        val checked = apps.map { blocked.contains(it.packageName) }.toBooleanArray()

        AlertDialog.Builder(this)
            .setTitle(R.string.screen_awareness_blocked_title)
            .setMultiChoiceItems(labels, checked) { _, which, isChecked ->
                checked[which] = isChecked
            }
            .setPositiveButton(R.string.save) { _, _ ->
                val chosen = apps.filterIndexed { index, _ -> checked[index] }
                    .map { it.packageName }
                if (chosen.size > ScreenTextRules.MAX_BLOCKED_APPS) {
                    Toast.makeText(
                        this,
                        getString(
                            R.string.screen_awareness_blocked_capped,
                            ScreenTextRules.MAX_BLOCKED_APPS,
                        ),
                        Toast.LENGTH_LONG,
                    ).show()
                }
                ScreenSettings.setBlockedPackages(this, chosen.toSet())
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

    private fun openSystemSettings(intent: Intent) {
        try {
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(this, getString(R.string.toast_no_settings_screen), Toast.LENGTH_SHORT)
                .show()
        }
    }
}
