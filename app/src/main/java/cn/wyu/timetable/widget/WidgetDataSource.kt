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
        val snapshot = AppCore.backgroundEvents.read()
        val semester = AppCore.prefs.selectedSemester.ifBlank { WeekMath.defaultSemesterCode(today) }
        val week = WeekMath.currentWeekFor(today, AppCore.courses.datesByWeek(semester))
            ?: AppCore.prefs.lastWeek(semester).takeIf { it > 0 } ?: 1
        val items = WidgetData.groupByDay(
            AppCore.courses.displayedWeekCoursesWithSwaps(semester, week), snapshot.exams,
            AppCore.courses.weekDates(semester, week), AppCore.courses.allDatedCourses().groupBy { it.semester }
                .mapValues { (_, rows) -> rows.map { it.name }.toSet() })
        return if (AppCore.db.currentOwner() == snapshot.owner) items else emptyList()
    }

    fun upcoming(context: Context): List<WidgetData.Item> {
        AppCore.init(context)
        val snapshot = AppCore.backgroundEvents.read()
        if (snapshot.owner != AppCore.db.currentOwner()) return emptyList()
        return WidgetData.upcoming(snapshot.courses, LocalDate.now(ZoneId.of("Asia/Shanghai")),
            System.currentTimeMillis(), snapshot.exams, snapshot.tasks)
    }
}
