package dev.jude.assistant.platform

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.RemoteViews
import dev.jude.assistant.R
import dev.jude.assistant.briefing.BriefingStore
import dev.jude.assistant.conversation.ConversationLaunch
import dev.jude.assistant.reminders.ReminderStore
import dev.jude.assistant.voice.VoiceEntry
import java.time.ZoneId

/**
 * Home-screen widget: the next item across reminders and briefings, the next reminder, the next
 * briefing, and one mic button that enters the voice turn through the same [VoiceEntry] intent as
 * the tile and the shortcut.
 *
 * Updates are passive: the stores are read here whenever Android asks for a redraw, plus an
 * explicit update broadcast after a reminder or briefing is saved, at boot, and when the launcher
 * resizes the widget. There is no polling service and no extra alarm.
 */
class JudeWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        appWidgetIds.forEach { refresh(context, appWidgetManager, it) }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle,
    ) {
        refresh(context, appWidgetManager, appWidgetId)
    }

    private fun refresh(context: Context, manager: AppWidgetManager, appWidgetId: Int) {
        val views = RemoteViews(context.packageName, R.layout.widget_jude)
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        val briefingStore = BriefingStore(context)
        val summary = WidgetNext.build(
            reminders = ReminderStore(context).all(),
            briefings = briefingStore.all(),
            briefingsEnabled = briefingStore.enabled(),
            now = now,
            zone = zone,
        )

        views.setTextViewText(R.id.widget_next, nextLine(context, summary.next))
        views.setTextViewText(R.id.widget_reminder, reminderLine(context, summary.reminder))
        views.setTextViewText(
            R.id.widget_briefing,
            context.getString(
                R.string.widget_briefing_line,
                summary.briefing?.time ?: context.getString(R.string.widget_briefing_off),
            ),
        )
        views.setOnClickPendingIntent(
            R.id.widget_mic,
            VoiceEntry.pendingIntent(context, VoiceEntry.REQUEST_CODE_WIDGET),
        )
        val open = openApp(context)
        views.setOnClickPendingIntent(R.id.widget_next, open)
        views.setOnClickPendingIntent(R.id.widget_reminder, open)
        manager.updateAppWidget(appWidgetId, views)
    }

    /** One line for whichever of the two comes first; either store may be empty. */
    private fun nextLine(context: Context, item: WidgetNext.Item?): String = when (item?.kind) {
        null -> context.getString(R.string.widget_nothing_scheduled)
        WidgetNext.Kind.REMINDER -> context.getString(
            R.string.widget_next_reminder,
            item.title,
            item.time,
        )
        WidgetNext.Kind.BRIEFING -> context.getString(R.string.widget_next_briefing, item.time)
    }

    private fun reminderLine(context: Context, item: WidgetNext.Item?): String =
        item?.let { context.getString(R.string.widget_reminder_line, it.title, it.time) }
            ?: context.getString(R.string.widget_nothing_scheduled)

    /** Tapping a schedule line opens Jude; only the mic starts a voice turn. */
    private fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        OPEN_REQUEST_CODE,
        ConversationLaunch.intent(context),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        private const val OPEN_REQUEST_CODE = 41_003

        /**
         * Asks the launcher to redraw every placed widget. Cheap and safe with none placed: the
         * stores call this after a save so a reminder or briefing edit is visible immediately.
         */
        fun requestUpdate(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(
                ComponentName(context, JudeWidgetProvider::class.java),
            )
            if (ids.isEmpty()) return
            val intent = Intent(context, JudeWidgetProvider::class.java)
                .setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
            context.sendBroadcast(intent)
        }
    }
}
