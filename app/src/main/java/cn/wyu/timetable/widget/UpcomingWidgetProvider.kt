package cn.wyu.timetable.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import cn.wyu.timetable.R

/** 桌面组件：显示今天和明天未开始课程。 */
class UpcomingWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { id ->
            val views = RemoteViews(context.packageName, R.layout.widget_list).apply {
                setRemoteAdapter(R.id.widget_list, Intent(context, UpcomingWidgetService::class.java).apply {
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                    data = android.net.Uri.parse("wyutimetable://widget/upcoming/$id")
                })
                setEmptyView(R.id.widget_list, R.id.widget_empty)
                setTextViewText(R.id.widget_title, "今明未结束课程")
            }
            manager.updateAppWidget(id, views)
        }
        manager.notifyAppWidgetViewDataChanged(ids, R.id.widget_list)
    }
}
