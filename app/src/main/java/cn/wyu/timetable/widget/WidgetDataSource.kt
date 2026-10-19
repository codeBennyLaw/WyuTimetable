package cn.wyu.timetable.widget

import android.content.Context
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.net.WeekMath
import java.time.LocalDate
import java.time.ZoneId

/** 在构建整份组件时读取数据，外框和列表使用同一次快照。 */
internal object WidgetDataSource {
    fun week(context: Context): List<WidgetData.Item> {
        AppCore.init(context)
        val today = LocalDate.now(ZoneId.of("Asia/Shanghai"))
        val semester = AppCore.prefs.selectedSemester.ifBlank { WeekMath.defaultSemesterCode(today) }
        val week = WeekMath.currentWeekFor(today, AppCore.courses.datesByWeek(semester))
            ?: AppCore.prefs.lastWeek(semester).takeIf { it > 0 } ?: 1
        return WidgetData.groupByDay(
            AppCore.courses.displayedWeekCoursesWithSwaps(semester, week), AppCore.exams.all(),
            AppCore.courses.weekDates(semester, week), AppCore.courses.allDatedCourses().groupBy { it.semester }
                .mapValues { (_, rows) -> rows.map { it.name }.toSet() })
    }

    fun upcoming(context: Context): List<WidgetData.Item> {
        AppCore.init(context)
        return WidgetData.upcoming(AppCore.courses.displayedDatedCourses(),
            LocalDate.now(ZoneId.of("Asia/Shanghai")), System.currentTimeMillis(),
            AppCore.exams.all(), AppCore.agendaTasks.all())
    }
}
