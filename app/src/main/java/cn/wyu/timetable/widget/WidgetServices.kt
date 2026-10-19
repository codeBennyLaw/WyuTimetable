package cn.wyu.timetable.widget

import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import android.widget.RemoteViewsService

/** Android 8–11 使用独立连接和不可变快照；兼容升级前桌面保存的服务请求。 */
private class WidgetFactory(
    private val context: Context,
    private val week: Boolean,
    private val theme: WidgetTheme,
    private val snapshot: String?
) : RemoteViewsService.RemoteViewsFactory {
    private var items: List<WidgetData.Item> = emptyList()
    override fun onCreate() = Unit
    override fun onDataSetChanged() {
        items = snapshot?.let(WidgetData::decodeSnapshot)
            ?: if (week) WidgetDataSource.week(context) else WidgetDataSource.upcoming(context)
    }
    override fun onDestroy() = Unit
    override fun getCount() = items.size
    override fun getViewAt(position: Int): RemoteViews = WidgetCollection.row(context, theme, items[position])
    override fun getLoadingView() = null
    override fun getViewTypeCount() = 2
    override fun getItemId(position: Int) = position.toLong()
    override fun hasStableIds() = false
}

class WeekWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsService.RemoteViewsFactory =
        WidgetFactory(applicationContext, true, WidgetTheme.fromIntent(applicationContext, intent),
            intent.getStringExtra(WidgetData.EXTRA_SNAPSHOT))
}

class UpcomingWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsService.RemoteViewsFactory =
        WidgetFactory(applicationContext, false, WidgetTheme.fromIntent(applicationContext, intent),
            intent.getStringExtra(WidgetData.EXTRA_SNAPSHOT))
}
