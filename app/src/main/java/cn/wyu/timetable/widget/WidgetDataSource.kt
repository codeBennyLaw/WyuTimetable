package cn.wyu.timetable.widget

import android.content.Context
import cn.wyu.timetable.AppCore
import cn.wyu.timetable.data.Exam
import cn.wyu.timetable.data.ExamClassification
import cn.wyu.timetable.net.WeekMath
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** 在构建整份组件时读取数据，外框和列表使用同一次快照。 */
internal object WidgetDataSource {
    private val zone = ZoneId.of("Asia/Shanghai")

    fun week(context: Context): List<WidgetData.Item> {
        AppCore.init(context)
        val today = LocalDate.now(zone)
        val owner = AppCore.db.currentOwner()
        val semester = AppCore.prefs.selectedSemester.ifBlank { WeekMath.defaultSemesterCode(today) }
        val week = WeekMath.currentWeekFor(today, AppCore.courses.datesByWeek(semester))
            ?: AppCore.prefs.lastWeek(semester).takeIf { it > 0 } ?: 1
        val dates = AppCore.courses.weekDates(semester, week)
        val exams = AppCore.exams.onDates(dates.values.toSet())
        val courseNames by lazy { AppCore.courses.datedCourseNames() }
        val tags = examTags(exams) { courseNames[it].orEmpty() }
        val items = WidgetData.groupByDay(AppCore.courses.displayedWeekCoursesWithSwaps(semester, week),
            exams, dates, examTags = tags)
        return if (AppCore.db.currentOwner() == owner) items else emptyList()
    }

    fun upcoming(context: Context): List<WidgetData.Item> {
        AppCore.init(context)
        val now = System.currentTimeMillis()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val snapshot = AppCore.backgroundEvents.read(today)
        if (snapshot.owner != AppCore.db.currentOwner()) return emptyList()
        val items = WidgetData.upcoming(snapshot.courses, today, now, snapshot.exams, snapshot.tasks) { dayExams ->
            // 只有实际展示考试时才补读历史摘要，保留跨学期的缓考和补考标签。
            val names = mutableMapOf<String, Set<String>>()
            examTags(dayExams) { semester ->
                names.getOrPut(semester) { AppCore.courses.projectedDatedCourseNames(semester) }
            }
        }
        return if (snapshot.owner == AppCore.db.currentOwner()) items else emptyList()
    }

    private fun examTags(exams: List<Exam>, courseNames: (String) -> Set<String>): Map<String, String> {
        if (exams.isEmpty()) return emptyMap()
        return ExamClassification.tagsForIds(AppCore.exams.classificationRows(), exams.map { it.id }.toSet(), courseNames)
    }
}
