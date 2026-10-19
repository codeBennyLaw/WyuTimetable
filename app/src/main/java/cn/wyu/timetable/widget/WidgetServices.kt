package cn.wyu.timetable.widget

import android.content.Context
import android.content.Intent
import android.view.View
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
    private val mode: Mode,
    private val snapshot: String? = null
) : RemoteViewsService.RemoteViewsFactory {

    enum class Mode { WEEK, UPCOMING }

    private var items: List<WidgetData.Item> = emptyList()
    private var theme: WidgetTheme? = null

    override fun onCreate() = Unit

    override fun onDataSetChanged() {
        theme = WidgetTheme.resolve(context)
        if (mode == Mode.UPCOMING && snapshot != null) {
            items = WidgetData.decodeSnapshot(snapshot)
            return
        }
        AppCore.init(context)
        val semester = AppCore.prefs.selectedSemester.ifBlank {
            WeekMath.defaultSemesterCode(LocalDate.now(ZoneId.of("Asia/Shanghai")))
        }
        items = when (mode) {
            Mode.WEEK -> WidgetData.groupByDay(
                AppCore.courses.displayedWeekCoursesWithSwaps(semester, currentWeek(semester)),
                AppCore.exams.all(), AppCore.courses.weekDates(semester, currentWeek(semester)),
                AppCore.courses.allDatedCourses().groupBy { it.semester }
                    .mapValues { (_, rows) -> rows.map { it.name }.toSet() }
            )
            Mode.UPCOMING -> WidgetData.upcoming(
                AppCore.courses.displayedDatedCourses(),
                LocalDate.now(ZoneId.of("Asia/Shanghai")),
                System.currentTimeMillis(), AppCore.exams.all(), AppCore.agendaTasks.all()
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
        val palette = theme ?: WidgetTheme.resolve(context)
        return when (item) {
            is WidgetData.Item.Header -> RemoteViews(context.packageName, palette.headerLayout).apply {
                setTextViewText(R.id.widget_header_text, item.label)
                palette.applyHeader(this)
                setOnClickFillInIntent(R.id.widget_header_text, Intent().apply {
                    if (item.date.isNotBlank()) {
                        putExtra(WidgetUpdater.EXTRA_AGENDA_DATE, item.date)
                        data = android.net.Uri.parse("wyutimetable://agenda/${item.date}")
                    }
                })
            }
            is WidgetData.Item.CourseRow -> RemoteViews(context.packageName, palette.courseLayout).apply {
                setTextViewText(R.id.widget_course_when, item.labels.ifBlank { item.time })
                setTextViewText(R.id.widget_course_clock, item.clockRange)
                setViewVisibility(R.id.widget_course_clock, if (item.clockRange.isBlank()) View.GONE else View.VISIBLE)
                setTextViewText(R.id.widget_course_name, item.name)
                setTextViewText(R.id.widget_course_place, item.location)
                setViewVisibility(R.id.widget_course_place, if (item.location.isBlank()) View.GONE else View.VISIBLE)
                palette.applyCourse(this)
                setOnClickFillInIntent(R.id.widget_course_root, Intent().apply {
                    if (item.date.isNotBlank()) {
                        putExtra(WidgetUpdater.EXTRA_AGENDA_DATE, item.date)
                        data = android.net.Uri.parse("wyutimetable://agenda/${item.date}")
                    }
                })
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
        WidgetFactory(applicationContext, WidgetFactory.Mode.UPCOMING, intent.getStringExtra(WidgetData.EXTRA_SNAPSHOT))
}
