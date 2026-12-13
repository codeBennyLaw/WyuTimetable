package cn.wyu.timetable.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import cn.wyu.timetable.R

/** 桌面组件：显示未来最近一天的课程和考试。 */
class UpcomingWidgetProvider : AppWidgetProvider() {
    override fun onEnabled(context: Context) = WidgetUpdater.scheduleMidnight(context)

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        WidgetUpdater.refreshFromBroadcast(context, goAsync())
    }

    override fun onDisabled(context: Context) = WidgetUpdater.cancelWhenUnused(context)

    internal fun update(context: Context, manager: AppWidgetManager, ids: IntArray, theme: WidgetTheme) {
        val items = WidgetDataSource.upcoming(context)
        val header = items.firstOrNull() as? WidgetData.Item.Header
        val meta = header?.label ?: "放假"
        WidgetCollection.publish(context, manager, ids, theme, UpcomingWidgetService::class.java, items,
            title = context.getString(R.string.widget_upcoming_title), meta = meta,
            emptyText = if (meta == "放假") meta else context.getString(R.string.widget_upcoming_empty),
            agendaDate = header?.date)
    }
}
