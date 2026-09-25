package cn.wyu.timetable.widget

import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.R
import cn.wyu.timetable.net.WeekMath
import java.time.LocalDate
import java.time.ZoneId

/** 两个组件共用的 RemoteViews 工厂。 */
private class WidgetFactory(
    private val context: Context,
    private val mode: Mode
) : RemoteViewsService.RemoteViewsFactory {

    enum class Mode { WEEK, UPCOMING }

    private var items: List<WidgetData.Item> = emptyList()

    override fun onCreate() = Unit

    override fun onDataSetChanged() {
        AppCore.init(context)
        val semester = AppCore.prefs.selectedSemester
        val courses = AppCore.courses.displayedWeekCourses(semester, currentWeek(semester))
        items = when (mode) {
            Mode.WEEK -> WidgetData.groupByDay(courses)
            Mode.UPCOMING -> WidgetData.upcoming(
                AppCore.courses.displayedDatedCourses(),
                LocalDate.now(ZoneId.of("Asia/Shanghai")),
                System.currentTimeMillis()
            )
        }
    }

    private fun currentWeek(semester: String): Int {
        val today = LocalDate.now(ZoneId.of("Asia/Shanghai"))
        return WeekMath.currentWeekFor(today, AppCore.courses.datesByWeek(semester))
            ?: AppCore.prefs.lastWeek(semester).takeIf { it > 0 }
            ?: 1
    }

    override fun onDestroy() = Unit
    override fun getCount() = items.size
    override fun getViewAt(position: Int): RemoteViews {
        val item = items[position]
        return when (item) {
            is WidgetData.Item.Header -> RemoteViews(context.packageName, R.layout.widget_item_header).apply {
                setTextViewText(R.id.widget_header_text, item.label)
            }
            is WidgetData.Item.CourseRow -> RemoteViews(context.packageName, R.layout.widget_item_course).apply {
                setTextViewText(R.id.widget_course_text, item.text)
                setTextViewText(R.id.widget_course_sub, item.sub)
            }
        }
    }

    override fun getLoadingView() = null
    override fun getViewTypeCount() = 2
    override fun getItemId(position: Int) = position.toLong()
    override fun hasStableIds() = false
}

class WeekWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsService.RemoteViewsFactory =
        WidgetFactory(applicationContext, WidgetFactory.Mode.WEEK)
}

class UpcomingWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsService.RemoteViewsFactory =
        WidgetFactory(applicationContext, WidgetFactory.Mode.UPCOMING)
}
