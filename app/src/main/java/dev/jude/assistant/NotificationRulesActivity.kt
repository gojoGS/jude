package dev.jude.assistant

import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import dev.jude.assistant.databinding.ActivityNotificationRulesBinding
import java.util.Locale

/**
 * Per-app and per-sender notification rules. A rule mutes an app, lets it interrupt quiet hours,
 * or explicitly allows it. The app picker reads current notifications first, then installed
 * launcher apps, and always accepts a typed package name for an app that is not installed.
 */
class NotificationRulesActivity : JudeActivity() {

    private lateinit var binding: ActivityNotificationRulesBinding
    private lateinit var views: SettingsViews
    private val store by lazy { NotificationRules(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)
        binding = ActivityNotificationRulesBinding.inflate(layoutInflater)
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
        buildContent()
    }

    private fun buildContent() {
        binding.content.removeAllViews()
        val rules = store.all()

        views.section(getString(R.string.notif_rules_section))
        if (rules.isEmpty()) {
            views.paragraph(getString(R.string.notif_rules_empty))
        } else {
            rules.forEachIndexed { index, rule ->
                views.buttonRow(
                    AppLabel.of(this, rule.packageName),
                    ruleSummary(rule),
                ) { showEditor(index) }
            }
        }
        views.buttonRow(
            getString(R.string.notif_rules_add),
            getString(R.string.notif_rules_add_summary),
        ) { showAppPicker() }

        views.section(getString(R.string.notif_rules_quiet_hours_section))
        val briefingStore = BriefingStore(this)
        val start = briefingStore.quietStartMinutes()
        val end = briefingStore.quietEndMinutes()
        if (start == end) {
            views.infoRow(
                getString(R.string.notif_rules_quiet_hours),
                getString(R.string.notif_rules_quiet_hours_off),
            )
        } else {
            views.infoRow(
                getString(R.string.notif_rules_quiet_hours),
                getString(
                    R.string.notif_rules_quiet_hours_summary,
                    clock(start),
                    clock(end),
                ),
            )
        }
        views.buttonRow(
            getString(R.string.notif_rules_edit_quiet_hours),
            getString(R.string.notif_rules_edit_quiet_hours_summary),
        ) { startActivity(Intent(this, BriefingsActivity::class.java)) }

        if (!CapabilityState.notificationAccess(this)) {
            views.paragraph(getString(R.string.notif_rules_no_notification_access))
        }
    }

    private fun ruleSummary(rule: NotificationRule): String {
        val mode = getString(
            when (rule.mode) {
                NotificationRuleMode.ALLOW -> R.string.notif_rules_mode_allow
                NotificationRuleMode.MUTE -> R.string.notif_rules_mode_mute
                NotificationRuleMode.INTERRUPT -> R.string.notif_rules_mode_interrupt
            },
        )
        val sender = if (rule.isSenderRule) {
            getString(R.string.notif_rules_row_sender, rule.senderFilter)
        } else {
            getString(R.string.notif_rules_row_all_senders)
        }
        val note = rule.note.takeIf { it.isNotBlank() }?.let { " · ${clip(it, 60)}" }.orEmpty()
        return "$mode · $sender$note"
    }

    // --------------------------------------------------------------- app picker

    private data class AppChoice(val label: String, val packageName: String)

    private fun showAppPicker() {
        val choices = appChoices()
        val labels = choices
            .map { "${it.label} · ${it.packageName}" }
            .toMutableList()
        labels.add(getString(R.string.notif_rules_pick_app_package))
        AlertDialog.Builder(this)
            .setTitle(R.string.notif_rules_pick_app)
            .setItems(labels.toTypedArray()) { _, which ->
                val chosen = choices.getOrNull(which)
                if (chosen == null) askForPackage() else showEditor(null, chosen.packageName)
            }
            .setNegativeButton(R.string.notif_rules_cancel, null)
            .show()
            .also { judeSkin.applyDialog(it) }
    }

    private fun askForPackage() {
        val field = editField("", getString(R.string.notif_rules_package_hint), multiline = false).apply {
            inputType = InputType.TYPE_CLASS_TEXT
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.notif_rules_pick_app_package)
            .setView(wrap(field, getString(R.string.notif_rules_package_label)))
            .setPositiveButton(R.string.notif_rules_save, null)
            .setNegativeButton(R.string.notif_rules_cancel, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val packageName = field.text.toString().trim()
                if (packageName.isEmpty()) {
                    field.requestFocus()
                    return@setOnClickListener
                }
                dialog.dismiss()
                showEditor(null, packageName)
            }
        }
        dialog.show()
        judeSkin.applyDialog(dialog)
    }

    private fun appChoices(): List<AppChoice> {
        val seen = LinkedHashMap<String, String>()
        store.all().forEach { seen.putIfAbsent(it.packageName, AppLabel.of(this, it.packageName)) }
        JudeNotificationListener.activeNotifications()?.forEach { notification ->
            seen.putIfAbsent(
                notification.packageName,
                AppLabel.of(this, notification.packageName),
            )
        }
        val pm = packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        try {
            pm.queryIntentActivities(launcher, 0).forEach { info ->
                val activityInfo = info.activityInfo ?: return@forEach
                seen.putIfAbsent(activityInfo.packageName, info.loadLabel(pm).toString())
            }
        } catch (e: Exception) {
            // A restricted package manager still leaves the typed package name path.
        }
        return seen
            .map { AppChoice(label = it.value, packageName = it.key) }
            .sortedBy { it.label.lowercase(Locale.US) }
    }

    // ----------------------------------------------------------------- editor

    private fun showEditor(index: Int?, newPackage: String? = null) {
        val existing = index?.let { store.all().getOrNull(it) }
        val packageName = existing?.packageName ?: newPackage.orEmpty()
        var mode = existing?.mode ?: NotificationRuleMode.ALLOW

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), 0, dp(20), dp(4))
        }

        val app = TextView(this).apply {
            text = "${AppLabel.of(this@NotificationRulesActivity, packageName)}\n$packageName"
            setTextColor(judePalette.textPrimary)
            textSize = 14f
            typeface = judeType.bodyStrong
            setPadding(0, dp(12), 0, dp(12))
        }
        container.addView(app)
        container.addView(
            views.subtitleView(getString(R.string.notif_rules_mode)).apply {
                setPadding(0, dp(8), 0, dp(4))
            },
        )
        val modeRow = actionRow("")
        container.addView(modeRow)
        fun renderMode() {
            modeRow.text = "${getString(modeLabel(mode))} · ${modeDetail(mode)}"
        }
        renderMode()
        modeRow.setOnClickListener { pickMode(mode) { picked -> mode = picked; renderMode() } }

        container.addView(
            views.subtitleView(getString(R.string.notif_rules_field_sender)).apply {
                setPadding(0, dp(12), 0, dp(4))
            },
        )
        val sender = editField(
            existing?.senderFilter.orEmpty(),
            getString(R.string.notif_rules_field_sender_hint),
            multiline = false,
        )
        container.addView(sender)

        container.addView(
            views.subtitleView(getString(R.string.notif_rules_field_note)).apply {
                setPadding(0, dp(12), 0, dp(4))
            },
        )
        val note = editField(
            existing?.note.orEmpty(),
            getString(R.string.notif_rules_field_note_hint),
            multiline = false,
        )
        container.addView(note)

        val dialog = AlertDialog.Builder(this)
            .setTitle(
                if (existing == null) R.string.notif_rules_add_title else R.string.notif_rules_edit_title,
            )
            .setView(ScrollView(this).apply { addView(container) })
            .setPositiveButton(R.string.notif_rules_save, null)
            .setNegativeButton(R.string.notif_rules_cancel, null)
            .apply { if (existing != null) setNeutralButton(R.string.notif_rules_delete, null) }
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val senderText = sender.text.toString().trim()
                val noteText = note.text.toString().trim()
                when {
                    senderText.length > MAX_SENDER ->
                        toast(getString(R.string.notif_rules_sender_too_long, MAX_SENDER))
                    noteText.length > MAX_NOTE ->
                        toast(getString(R.string.notif_rules_note_too_long, MAX_NOTE))
                    else -> {
                        val rule = NotificationRule(
                            packageName = packageName,
                            sender = senderText,
                            mode = mode,
                            note = noteText,
                        )
                        val saved = if (existing == null) {
                            store.add(rule).also {
                                if (!it) toast(getString(R.string.notif_rules_cap, NotificationRuleMatch.MAX_RULES))
                            }
                        } else {
                            store.update(index, rule)
                        }
                        if (saved) {
                            dialog.dismiss()
                            toast(getString(R.string.notif_rules_edited))
                            buildContent()
                        }
                    }
                }
            }
            if (existing != null) {
                dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                    dialog.dismiss()
                    confirmDelete(index)
                }
            }
        }
        dialog.setOnDismissListener {
            sender.clearFocus()
            note.clearFocus()
        }
        dialog.show()
        judeSkin.applyDialog(dialog)
    }

    private fun pickMode(current: NotificationRuleMode, onPicked: (NotificationRuleMode) -> Unit) {
        val modes = NotificationRuleMode.entries
        val labels = modes.map { "${getString(modeLabel(it))} · ${modeDetail(it)}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(R.string.notif_rules_mode)
            .setSingleChoiceItems(labels, modes.indexOf(current)) { dialog, which ->
                onPicked(modes[which])
                dialog.dismiss()
            }
            .setNegativeButton(R.string.notif_rules_cancel, null)
            .show()
            .also { judeSkin.applyDialog(it) }
    }

    private fun confirmDelete(index: Int) {
        val rule = store.all().getOrNull(index) ?: return
        AlertDialog.Builder(this)
            .setTitle(R.string.notif_rules_delete_title)
            .setMessage(
                getString(
                    R.string.notif_rules_delete_message,
                    AppLabel.of(this, rule.packageName),
                ),
            )
            .setPositiveButton(R.string.notif_rules_delete) { _, _ ->
                store.remove(index)
                toast(getString(R.string.notif_rules_deleted))
                buildContent()
            }
            .setNegativeButton(R.string.notif_rules_cancel, null)
            .show()
            .also { judeSkin.applyDialog(it) }
    }

    // ------------------------------------------------------------------ views

    private fun modeLabel(mode: NotificationRuleMode): Int = when (mode) {
        NotificationRuleMode.ALLOW -> R.string.notif_rules_mode_allow
        NotificationRuleMode.MUTE -> R.string.notif_rules_mode_mute
        NotificationRuleMode.INTERRUPT -> R.string.notif_rules_mode_interrupt
    }

    private fun modeDetail(mode: NotificationRuleMode): String = getString(
        when (mode) {
            NotificationRuleMode.ALLOW -> R.string.notif_rules_mode_allow_detail
            NotificationRuleMode.MUTE -> R.string.notif_rules_mode_mute_detail
            NotificationRuleMode.INTERRUPT -> R.string.notif_rules_mode_interrupt_detail
        },
    )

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

    /** A labeled field for one small dialog that has no SettingsViews list to append to. */
    private fun wrap(field: EditText, label: String): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), 0, dp(20), dp(4))
            addView(
                views.titleView(label).apply {
                    setPadding(0, dp(12), 0, dp(4))
                },
            )
            addView(field)
        }

    private fun clock(minutes: Int): String =
        BriefingPolicy.timeLabel((minutes / 60) % 24, minutes % 60)

    private fun clip(value: String, limit: Int): String =
        if (value.length <= limit) value else value.take(limit - 1).trimEnd() + "…"

    private fun toast(text: String) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
    }

    private fun dp(value: Int): Int = views.dp(value)

    private companion object {
        const val MAX_SENDER = 80
        const val MAX_NOTE = 200
    }
}
