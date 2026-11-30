package dev.jude.assistant.briefing

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.jude.assistant.diagnostics.EventLog
import java.time.ZoneId

/**
 * Fires a scheduled briefing, even when the app is in the background or killed.
 *
 * The receiver only makes cheap decisions and re-arms the schedule; the chat turn itself runs in
 * [BriefingService]. Re-arming first means a crash, a skip, or a killed process never loses the
 * next day's briefing.
 */
class BriefingReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra(EXTRA_ID, -1L)
        if (id <= 0L) return

        val store = BriefingStore(context)
        val briefing = store.get(id) ?: return
        val now = System.currentTimeMillis()
        val scheduler = BriefingScheduler(context)

        val lastDelivered = store.run(id)
            ?.takeIf { it.outcome == BriefingRun.DELIVERED }
            ?.at
        val skip = BriefingPolicy.skipReason(
            masterEnabled = store.enabled(),
            briefingEnabled = briefing.enabled,
            running = false,
            now = now,
            lastDeliveredAt = lastDelivered,
        )
        // Paused and switched-off briefings stay silent and are not re-armed.
        if (skip == BriefingPolicy.SkipReason.FEATURE_OFF ||
            skip == BriefingPolicy.SkipReason.DISABLED
        ) {
            return
        }

        val zone = ZoneId.systemDefault()
        val quietStart = store.quietStartMinutes()
        val quietEnd = store.quietEndMinutes()
        val minutes = BriefingSchedule.minuteOfDay(now, zone)
        if (BriefingSchedule.inQuietHours(minutes, quietStart, quietEnd)) {
            // Deliver at the end of the window instead of ringing through the night.
            val at = BriefingSchedule.quietHoursEnd(now, quietStart, quietEnd, zone)
            val label = BriefingPolicy.timeLabel((quietEnd / 60) % 24, quietEnd % 60)
            store.setRun(
                id,
                BriefingRun(now, BriefingRun.SKIPPED, "Quiet hours · waits until $label"),
            )
            scheduler.scheduleAt(briefing, at)
            EventLog.add("Briefing ${briefing.name} deferred past quiet hours to $label")
            return
        }

        // Re-arm before the run so the series survives a crash or a killed service.
        scheduler.scheduleNext(briefing, now + 1_000L)

        if (skip != null) {
            store.setRun(id, BriefingRun(now, BriefingRun.SKIPPED, skip.detail))
            EventLog.add("Briefing ${briefing.name} skipped: ${skip.detail}")
            return
        }

        BriefingService.start(context, briefing)
    }

    companion object {
        const val EXTRA_ID = "briefing_id"
    }
}
