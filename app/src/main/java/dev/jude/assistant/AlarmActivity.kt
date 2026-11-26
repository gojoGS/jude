package dev.jude.assistant

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import dev.jude.assistant.databinding.ActivityAlarmBinding
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Lock-screen alarm surface for a reminder that just fired. The notification carries the same
 * Dismiss and Snooze actions, so the activity only forwards the choice to [ReminderReceiver] and
 * finishes; the receiver owns rescheduling and notification bookkeeping.
 */
class AlarmActivity : JudeActivity() {

    private lateinit var binding: ActivityAlarmBinding
    private var reminderId = -1L
    private var kind = "alarm"
    private var label = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        setFinishOnTouchOutside(false)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        binding = ActivityAlarmBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.dismiss.setOnClickListener {
            send(ReminderActions.ACTION_DISMISS)
            finish()
        }
        binding.snooze.setOnClickListener {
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
            ?.takeIf { it == "timer" || it == "alarm" }
            ?: "alarm"
        label = intent.getStringExtra(ReminderReceiver.EXTRA_LABEL).orEmpty()
        val triggerAt = intent.getLongExtra(ReminderReceiver.EXTRA_TRIGGER_AT, System.currentTimeMillis())

        binding.kind.text = if (kind == "timer") "TIMER FINISHED" else "ALARM"
        binding.time.text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(triggerAt))
        binding.label.text = when {
            label.isNotBlank() -> label
            kind == "timer" -> "Your timer is done."
            else -> "It is time."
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
