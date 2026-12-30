package com.xilon.jarvis

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

/**
 * XILON HUD Home Screen App Widget providing live pending tasks preview and 1-tap voice launch.
 */
class XilonHudWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        for (widgetId in appWidgetIds) {
            updateWidget(context, appWidgetManager, widgetId)
        }
    }

    companion object {
        fun refreshAll(context: Context) {
            runCatching {
                val appCtx = context.applicationContext
                val mgr = AppWidgetManager.getInstance(appCtx) ?: return
                val ids = mgr.getAppWidgetIds(ComponentName(appCtx, XilonHudWidgetProvider::class.java))
                for (id in ids) {
                    updateWidget(appCtx, mgr, id)
                }
            }
        }

        private fun updateWidget(context: Context, mgr: AppWidgetManager, widgetId: Int) {
            val views = RemoteViews(context.packageName, R.layout.widget_xilon_hud)

            val pending = runCatching { LocalTasksVault(context).pending() }.getOrDefault(emptyList())
            val subtitle = if (pending.isEmpty()) {
                "Atinge pentru Mod Vocal Live"
            } else {
                "${pending.size} ${if (pending.size == 1) "sarcină activă" else "sarcini active"} • Atinge Voice"
            }
            val tasksPreview = if (pending.isEmpty()) {
                "Nicio sarcină restantă"
            } else {
                pending.take(3).joinToString(" • ") { it.title.take(32) }
            }
            views.setTextViewText(R.id.widget_subtitle_text, subtitle)
            views.setTextViewText(R.id.widget_tasks_text, tasksPreview)

            val intent = Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                putExtra("action_open_voice", true)
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                0,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            views.setOnClickPendingIntent(R.id.widget_root_layout, pendingIntent)
            mgr.updateAppWidget(widgetId, views)
        }
    }
}
