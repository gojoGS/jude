package dev.jude.assistant

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.os.Bundle
import android.widget.RemoteViews

/**
 * Home-screen widget: the Jude name and one mic button that enters the voice turn through the
 * same [VoiceEntry] intent as the tile and the shortcut. There is no configuration activity; the
 * click target is applied on add, on resize and whenever the launcher asks for an update.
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
        views.setOnClickPendingIntent(
            R.id.widget_mic,
            VoiceEntry.pendingIntent(context, VoiceEntry.REQUEST_CODE_WIDGET),
        )
        manager.updateAppWidget(appWidgetId, views)
    }
}
