package cn.wyu.timetable.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import cn.wyu.timetable.R
import java.time.LocalDate
import java.time.ZoneId

/** 桌面组件：按星期显示本周课程。 */
class WeekWidgetProvider : AppWidgetProvider() {
    override fun onEnabled(context: Context) = WidgetUpdater.scheduleMidnight(context)

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        WidgetUpdater.scheduleMidnight(context)
        update(context, manager, ids, WidgetTheme.resolve(context))
    }

    internal fun update(context: Context, manager: AppWidgetManager, ids: IntArray, theme: WidgetTheme) {
        ids.forEach { id ->
            val views = RemoteViews(context.packageName, theme.containerLayout).apply {
                setRemoteAdapter(R.id.widget_list, Intent(context, WeekWidgetService::class.java).apply {
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                    theme.attachTo(this)
                    data = android.net.Uri.parse("wyutimetable://widget/week/$id/${theme.key}")
                })
                setEmptyView(R.id.widget_list, R.id.widget_empty)
                setTextViewText(R.id.widget_empty, context.getString(R.string.widget_week_empty))
                setTextViewText(R.id.widget_title, context.getString(R.string.widget_week_title))
                val today = LocalDate.now(ZoneId.of("Asia/Shanghai"))
                setTextViewText(R.id.widget_meta, "${today.monthValue}.${today.dayOfMonth}")
                val open = WidgetUpdater.openApp(context)
                setOnClickPendingIntent(R.id.widget_header, open)
                setOnClickPendingIntent(R.id.widget_empty, open)
                setPendingIntentTemplate(R.id.widget_list, WidgetUpdater.openApp(context, forCollection = true))
            }
            manager.updateAppWidget(id, views)
        }
        manager.notifyAppWidgetViewDataChanged(ids, R.id.widget_list)
    }
}
