package dev.jude.assistant.reminders

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import android.widget.TextView
import dev.jude.assistant.R
import dev.jude.assistant.platform.JudeActivity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Lock-screen surface for a reminder that just fired. The notification carries the same Done and
 * Snooze actions, so the activity only forwards the choice to [ReminderReceiver] and finishes; the
 * receiver owns rescheduling and notification bookkeeping.
 */
class AlarmActivity : JudeActivity() {

    private var reminderId = -1L
    private var kind = ReminderLogic.KIND_ALARM
    private var label = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        setFinishOnTouchOutside(false)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        setContentView(R.layout.activity_alarm)

        findViewById<TextView>(R.id.done).setOnClickListener {
            send(ReminderActions.ACTION_DONE)
            finish()
        }
        findViewById<TextView>(R.id.snooze).setOnClickListener {
            send(ReminderActions.ACTION_SNOOZE)
            finish()
        }

        render(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        render(intent)
    }

    private fun render(intent: Intent) {
        reminderId = intent.getLongExtra(ReminderReceiver.EXTRA_ID, -1L)
        kind = intent.getStringExtra(ReminderReceiver.EXTRA_KIND)
            ?.takeIf {
                it == ReminderLogic.KIND_TIMER ||
                    it == ReminderLogic.KIND_ALARM ||
                    it == ReminderLogic.KIND_TASK
            }
            ?: ReminderLogic.KIND_ALARM
        label = intent.getStringExtra(ReminderReceiver.EXTRA_LABEL).orEmpty()
        val note = intent.getStringExtra(ReminderReceiver.EXTRA_NOTE).orEmpty()
        val triggerAt = intent.getLongExtra(ReminderReceiver.EXTRA_TRIGGER_AT, System.currentTimeMillis())

        findViewById<TextView>(R.id.kind).text = getString(
            when (kind) {
                ReminderLogic.KIND_TIMER -> R.string.alarm_kind_timer
                ReminderLogic.KIND_TASK -> R.string.alarm_kind_task
                else -> R.string.alarm_kind
            },
        )
        findViewById<TextView>(R.id.time).text =
            SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(triggerAt))
        findViewById<TextView>(R.id.label).text = when {
            label.isNotBlank() && note.isNotBlank() -> "$label\n$note"
            label.isNotBlank() -> label
            kind == ReminderLogic.KIND_TIMER -> getString(R.string.alarm_body_timer)
            else -> getString(R.string.alarm_body)
        }
    }

    private fun send(action: String) {
        if (reminderId <= 0) return
        sendBroadcast(
            Intent(this, ReminderReceiver::class.java).apply {
                this.action = action
                putExtra(ReminderReceiver.EXTRA_ID, reminderId)
                putExtra(ReminderReceiver.EXTRA_KIND, kind)
                putExtra(ReminderReceiver.EXTRA_LABEL, label)
            },
        )
    }
}
