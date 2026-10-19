package cn.wyu.timetable.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.widget.RemoteViews
import cn.wyu.timetable.R

/** 桌面组件：显示未来最近一天的课程和考试。 */
class UpcomingWidgetProvider : AppWidgetProvider() {
    override fun onEnabled(context: Context) = WidgetUpdater.scheduleMidnight(context)

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        WidgetUpdater.scheduleMidnight(context)
        update(context, manager, ids, WidgetTheme.resolve(context))
    }

    internal fun update(context: Context, manager: AppWidgetManager, ids: IntArray, theme: WidgetTheme) {
        val items = WidgetDataSource.upcoming(context)
        val header = items.firstOrNull() as? WidgetData.Item.Header
        val meta = header?.label ?: "放假"
        val agendaDate = header?.date
        ids.forEach { id ->
            val views = RemoteViews(context.packageName, theme.containerLayout).apply {
                WidgetCollection.bind(context, this, id, theme, items, UpcomingWidgetService::class.java)
                setEmptyView(R.id.widget_list, R.id.widget_empty)
                setTextViewText(R.id.widget_empty, if (meta == "放假") meta else context.getString(R.string.widget_upcoming_empty))
                setTextViewText(R.id.widget_title, context.getString(R.string.widget_upcoming_title))
                setTextViewText(R.id.widget_meta, meta)
                val open = WidgetUpdater.openApp(context, agendaDate = agendaDate)
                setOnClickPendingIntent(R.id.widget_header, open)
                setOnClickPendingIntent(R.id.widget_empty, open)
                setPendingIntentTemplate(R.id.widget_list, WidgetUpdater.openApp(context, forCollection = true))
                theme.applyContainer(this)
            }
            manager.updateAppWidget(id, views)
        }
        if (android.os.Build.VERSION.SDK_INT < 31) manager.notifyAppWidgetViewDataChanged(ids, R.id.widget_list)
    }
}
