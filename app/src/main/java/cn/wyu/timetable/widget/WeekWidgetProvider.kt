package cn.wyu.timetable.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import cn.wyu.timetable.R
import java.time.LocalDate
import java.time.ZoneId

/** 桌面组件：按星期显示本周课程。 */
class WeekWidgetProvider : AppWidgetProvider() {
    override fun onEnabled(context: Context) = WidgetUpdater.scheduleMidnight(context)

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        WidgetUpdater.refreshFromBroadcast(context, goAsync())
    }

    override fun onDisabled(context: Context) = WidgetUpdater.cancelWhenUnused(context)

    internal fun update(context: Context, manager: AppWidgetManager, ids: IntArray, theme: WidgetTheme) {
        val items = WidgetDataSource.week(context)
        val today = LocalDate.now(ZoneId.of("Asia/Shanghai"))
        WidgetCollection.publish(context, manager, ids, theme, WeekWidgetService::class.java, items,
            title = context.getString(R.string.widget_week_title),
            meta = "${today.monthValue}.${today.dayOfMonth}",
            emptyText = context.getString(R.string.widget_week_empty))
    }
}
