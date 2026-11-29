package dev.jude.assistant

import android.app.AlarmManager
import android.app.TimePickerDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.Manifest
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
import androidx.core.content.ContextCompat
import com.google.android.material.switchmaterial.SwitchMaterial
import dev.jude.assistant.databinding.ActivityBriefingsBinding
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale


/**
 * Scheduled briefings: Jude starts a turn on its own at the times the user opts into and delivers
 * the answer as a quiet notification. The list starts empty, so nothing here runs by default.
 */
class BriefingsActivity : JudeActivity() {

    private lateinit var binding: ActivityBriefingsBinding
    private lateinit var views: SettingsViews
    private val store by lazy { BriefingStore(this) }
    private val timeFormat = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val dateFormat = SimpleDateFormat("MMM d", Locale.getDefault())

    /** A run can finish while this screen is open; its last-run line must not wait for a resume. */
    private val runReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            buildContent()
        }
    }

    /** Asked once, when the user creates the first briefing: a brief must be able to notify. */
    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { buildContent() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)
        binding = ActivityBriefingsBinding.inflate(layoutInflater)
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

    override fun onStart() {
        super.onStart()
        ContextCompat.registerReceiver(
            this,
            runReceiver,
            IntentFilter(BRIEFING_RUN_ACTION),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    override fun onStop() {
        runCatching { unregisterReceiver(runReceiver) }
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        // A briefing can fire while this screen is open; the last-run lines must stay current.
        buildContent()
    }

    private fun buildContent() {
        binding.content.removeAllViews()

        views.section("DELIVERY")
        views.switchRow(
            "Briefings",
            "Master switch. Jude only starts a turn on its own after you add a briefing.",
            store.enabled(),
        ) { enabled ->
            store.setEnabled(enabled)
            val scheduler = BriefingScheduler(this)
            if (enabled) scheduler.rescheduleAll() else scheduler.cancelAll()
            buildContent()
        }

        views.buttonRow(
            "Quiet hours start",
            "${clock(store.quietStartMinutes())} · briefings wait for the window to end",
        ) { pickQuietTime(start = true) }
        views.buttonRow(
            "Quiet hours end",
            "${clock(store.quietEndMinutes())} · set both times the same to disable",
        ) { pickQuietTime(start = false) }

        if (!NotificationManagerCompat.from(this).areNotificationsEnabled()) {
            views.infoRow(
                "Notifications are off",
                "Android will not show a briefing until you allow notifications for Jude.",
            )
        }
        val alarms = getSystemService(AlarmManager::class.java)
        if (alarms?.canScheduleExactAlarms() == false) {
            views.infoRow(
                "Exact alarms are off",
                "Android may deliver a briefing a little late.",
            )
        }

        views.section("SCHEDULED")
        val briefings = store.all()
        if (briefings.isEmpty()) {
            views.paragraph(
                "No briefings yet. Add a name, the prompt Jude should run, a time, and the days " +
                    "it should run.",
            )
        } else {
            briefings.forEach { briefing ->
                views.buttonRow(briefing.name, summary(briefing)) { showEditor(briefing) }
            }
        }
        views.buttonRow(
            "Add briefing",
            if (briefings.isEmpty()) {
                "Run a prompt on its own and notify you"
            } else {
                "Another prompt on its own schedule"
            },
        ) { showEditor(null) }
    }

    private fun summary(briefing: Briefing): String {
        val schedule = "${BriefingPolicy.timeLabel(briefing.hour, briefing.minute)} · " +
            "${BriefingPolicy.daysLabel(briefing.days.toSet())}"
        val state = if (briefing.enabled) "On" else "Off"
        val interrupt = if (briefing.interrupt) " · interrupts quiet hours" else ""
        return "$schedule · $state$interrupt · ${lastRun(briefing.id)}"
    }

    private fun lastRun(id: Long): String {
        val run = store.run(id) ?: return "Never run"
        val outcome = when (run.outcome) {
            BriefingRun.DELIVERED -> "Delivered"
            BriefingRun.FAILED -> "Failed"
            else -> "Skipped"
        }
        val detail = if (run.outcome == BriefingRun.DELIVERED) "" else run.detail.take(60)
        return buildString {
            append(outcome)
            append(' ')
            append(stamp(run.at))
            if (detail.isNotBlank()) {
                append(" · ")
                append(detail)
            }
        }
    }

    private fun stamp(at: Long): String {
        val now = Calendar.getInstance()
        val then = Calendar.getInstance().apply { timeInMillis = at }
        val today = now.get(Calendar.YEAR) == then.get(Calendar.YEAR) &&
            now.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR)
        return (if (today) timeFormat else dateFormat).format(Date(at))
    }

    // ------------------------------------------------------------- quiet hours

    private fun pickQuietTime(start: Boolean) {
        val current = if (start) store.quietStartMinutes() else store.quietEndMinutes()
        TimePickerDialog(
            this,
            { _, hour, minute ->
                val minutes = hour * 60 + minute
                if (start) {
                    store.setQuietHours(minutes, store.quietEndMinutes())
                } else {
                    store.setQuietHours(store.quietStartMinutes(), minutes)
                }
                buildContent()
            },
            current / 60,
            current % 60,
            true,
        ).show()
    }

    // ---------------------------------------------------------------- editor

    private fun showEditor(existing: Briefing?) {
        var hour = existing?.hour ?: 7
        var minute = existing?.minute ?: 0
        var days = (existing?.days ?: listOf(1, 2, 3, 4, 5)).toSet()
        var speak = existing?.speak ?: false
        var interrupt = existing?.interrupt ?: false
        var enabled = existing?.enabled ?: true

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), 0, dp(20), dp(4))
        }

        fun caption(text: String) {
            container.addView(
                views.subtitleView(text).apply { setPadding(0, dp(12), 0, dp(4)) },
            )
        }

        val name = editField(existing?.name.orEmpty(), "Morning brief", multiline = false)
        val prompt = editField(
            existing?.prompt.orEmpty(),
            "Give me my morning brief: weather, today's calendar, and anything important in my inbox",
            multiline = true,
        )

        caption("NAME")
        container.addView(name)
        caption("PROMPT")
        container.addView(prompt)

        val timeRow = actionRow("")
        val daysRow = actionRow("")
        container.addView(timeRow)
        container.addView(daysRow)
        fun render() {
            timeRow.text = "Time · ${BriefingPolicy.timeLabel(hour, minute)}"
            daysRow.text = "Days · ${BriefingPolicy.daysLabel(days)}"
        }
        render()

        timeRow.setOnClickListener {
            TimePickerDialog(
                this,
                { _, selectedHour, selectedMinute ->
                    hour = selectedHour
                    minute = selectedMinute
                    render()
                },
                hour,
                minute,
                true,
            ).show()
        }
        daysRow.setOnClickListener {
            pickDays(days) { picked ->
                days = picked
                render()
            }
        }

        container.addView(
            toggleRow("Speak this briefing aloud", speak) { speak = it },
        )
        container.addView(
            toggleRow("Interrupt quiet hours", interrupt) { interrupt = it },
        )
        container.addView(
            toggleRow("Scheduled", enabled) { enabled = it },
        )

        val dialog = AlertDialog.Builder(this)
            .setTitle(if (existing == null) "Add briefing" else "Edit briefing")
            .setView(ScrollView(this).apply { addView(container) })
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
            .apply { if (existing != null) setNeutralButton("Delete", null) }
            .create()

        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val nameText = name.text.toString().trim()
                val promptText = prompt.text.toString().trim()
                when {
                    nameText.isEmpty() -> {
                        name.requestFocus()
                        Toast.makeText(this, "Give the briefing a name", Toast.LENGTH_SHORT).show()
                    }
                    promptText.isEmpty() -> {
                        prompt.requestFocus()
                        Toast.makeText(this, "Write the prompt Jude should run", Toast.LENGTH_SHORT)
                            .show()
                    }
                    days.isEmpty() -> {
                        Toast.makeText(this, "Pick at least one day", Toast.LENGTH_SHORT).show()
                    }
                    else -> {
                        save(existing, nameText, promptText, hour, minute, days, enabled, speak, interrupt)
                        dialog.dismiss()
                    }
                }
            }
            if (existing != null) {
                dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                    dialog.dismiss()
                    confirmDelete(existing)
                }
            }
        }
        dialog.setOnDismissListener {
            name.clearFocus()
            prompt.clearFocus()
        }
        dialog.show()
        judeSkin.applyDialog(dialog)
    }

    private fun save(
        existing: Briefing?,
        name: String,
        prompt: String,
        hour: Int,
        minute: Int,
        days: Set<Int>,
        enabled: Boolean,
        speak: Boolean,
        interrupt: Boolean,
    ) {
        // The first briefing turns the feature on; a later add respects the master switch.
        val firstBriefing = store.all().isEmpty()
        val briefing = Briefing(
            id = existing?.id ?: store.nextId(),
            name = name.take(80),
            prompt = prompt.take(4000),
            hour = hour,
            minute = minute,
            days = days.sorted(),
            enabled = enabled,
            speak = speak,
            interrupt = interrupt,
            createdAt = existing?.createdAt ?: System.currentTimeMillis(),
        )
        if (existing == null) store.add(briefing) else store.update(briefing)
        if (firstBriefing) {
            store.setEnabled(true)
            askForNotificationPermission()
        }

        // Keep the pinned conversation title in step with a rename.
        if (existing != null && existing.name != briefing.name) {
            val conversationId = BriefingPolicy.conversationId(briefing.id)
            val pinned = ConversationMetaStore.titleOverride(this, conversationId)
            if (pinned == BriefingPolicy.conversationTitle(existing.name)) {
                ConversationMetaStore.setTitleOverride(
                    this,
                    conversationId,
                    BriefingPolicy.conversationTitle(briefing.name),
                )
            }
        }

        val scheduler = BriefingScheduler(this)
        if (briefing.enabled && store.enabled()) {
            scheduler.scheduleNext(briefing)
        } else {
            scheduler.cancel(briefing.id)
        }
        buildContent()
    }

    private fun askForNotificationPermission() {
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun confirmDelete(briefing: Briefing) {        AlertDialog.Builder(this)
            .setTitle("Delete briefing?")
            .setMessage("\"${briefing.name}\" will stop running and be removed from this phone.")
            .setPositiveButton("Delete") { _, _ ->
                BriefingScheduler(this).cancel(briefing.id)
                store.remove(briefing.id)
                buildContent()
            }
            .setNegativeButton("Cancel", null)
            .show()
            .also { judeSkin.applyDialog(it) }
    }

    private fun pickDays(current: Set<Int>, onPicked: (Set<Int>) -> Unit) {
        val labels = arrayOf<CharSequence>(
            "Monday",
            "Tuesday",
            "Wednesday",
            "Thursday",
            "Friday",
            "Saturday",
            "Sunday",
        )
        val working = current.toMutableSet()
        val dialog = AlertDialog.Builder(this)
            .setTitle("Days")
            .setMultiChoiceItems(labels, BooleanArray(7) { (it + 1) in current }) {
                    _,
                    which,
                    checked,
                ->
                val day = which + 1
                if (checked) working.add(day) else working.remove(day)
            }
            .setPositiveButton("Done", null)
            .setNegativeButton("Cancel", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (working.isEmpty()) {
                    Toast.makeText(this, "Pick at least one day", Toast.LENGTH_SHORT).show()
                } else {
                    onPicked(working.toSet())
                    dialog.dismiss()
                }
            }
        }
        dialog.show()
        judeSkin.applyDialog(dialog)
    }

    // ------------------------------------------------------------------ views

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

    private fun clock(minutes: Int): String =
        BriefingPolicy.timeLabel((minutes / 60) % 24, minutes % 60)

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
