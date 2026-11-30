package cn.wyu.timetable.data

import cn.wyu.timetable.conflict.ProjectedCourse
import cn.wyu.timetable.conflict.SemesterConflictProjection

/** 一次课表或组件读取内共用学期候选和原始日期。 */
internal class WeekCourseProjection(
    private val courses: SemesterConflictProjection,
    private val swaps: DaySwapPlan,
    private val readDate: (week: Int, day: Int) -> String
) {
    private val allCourses by lazy(LazyThreadSafetyMode.NONE) { courses.all() }
    private val originalDates = mutableMapOf<Pair<Int, Int>, String>()

    fun dateFor(week: Int, day: Int): String =
        originalDates.getOrPut(week to day) { readDate(week, day) }

    fun week(
        week: Int,
        keepScheduledIfUndated: Boolean,
        dates: () -> Set<String>,
        dateInWeek: (Int) -> String
    ): List<ProjectedCourse> {
        val scheduled = courses.week(week)
        if (swaps.pairs.isEmpty()) return scheduled
        val visibleDates = dates()
        if (visibleDates.isEmpty()) return if (keepScheduledIfUndated) scheduled else emptyList()
        val undatedCourses = scheduled.filter { it.course.week == 0 && it.course.date.isBlank() }
        return swaps.projectWeek(allCourses + undatedCourses, week, visibleDates) { row ->
            if (row.week == week) dateInWeek(row.dayOfWeek) else dateFor(row.week, row.dayOfWeek)
        }
    }
}
