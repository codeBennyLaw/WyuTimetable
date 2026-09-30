package cn.wyu.timetable.sync

import cn.wyu.timetable.AppCore
import cn.wyu.timetable.data.StoredCourse
import cn.wyu.timetable.net.SemesterDiscovery
import cn.wyu.timetable.net.WeekMath
import java.time.LocalDate
import java.time.ZoneId

/** 冷启动只读对照当前学期；不写入课表，也不改变“最近刷新”。 */
object ColdStartScheduleCheck {
    fun hasChanges(): Boolean {
        val account = AppCore.account.get() ?: return false
        if (!account.hasPassword || AppCore.syncEngine.isRunning) return false
        val semester = SemesterDiscovery.candidateCodes(LocalDate.now(ZoneId.of("Asia/Shanghai"))).first()
        val saved = AppCore.courses.apiRows(semester)
        if (saved.isEmpty() || !AppCore.session.ensureSession(silent = true)) return false
        val client = AppCore.apiClient()
        val bulk = client.fetchSemesterBulk(semester)
        if (bulk.isEmpty() || bulk.any { it.weeks.isEmpty() }) return false
        val anchor = WeekMath.portalMonday(client.fetchWeekDates(semester, 1,
            "https://jxgl.wyu.edu.cn/new/student/xsgrkb/week.page?xnxqdm=$semester&zc=1"))
            ?: return false
        val ignored = saved.filter { it.userState != StoredCourse.STATE_UNTOUCHED }
            .map { CourseKeys.upgradedIdentity(it) }.toSet()
        val local = saved.asSequence().filter { it.userState == StoredCourse.STATE_UNTOUCHED }
            .associate { CourseKeys.upgradedIdentity(it) to listOf(it.name, it.teacher, it.location,
                it.date, it.startTime, it.endTime, it.periodEnd.toString(), it.periodsCsv()) }
        val remote = bulk.asSequence().flatMap { course ->
            course.weeks.asSequence().map { week ->
                val key = CourseKeys.sourceIdentity(semester, week, course.dayOfWeek,
                    course.periodStart, course.name, course.raw)
                key to listOf(course.name, course.teacher, course.location,
                    anchor.plusDays(((week - 1) * 7 + course.dayOfWeek - 1).toLong()).toString(),
                    course.startTime, course.endTime, course.periodEnd.toString(),
                    course.periods.sorted().joinToString(","))
            }
        }.filter { it.first !in ignored }.toMap()
        return local != remote
    }
}
