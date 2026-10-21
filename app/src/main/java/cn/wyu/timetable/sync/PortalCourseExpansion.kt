package cn.wyu.timetable.sync

import cn.wyu.timetable.data.StoredCourse
import cn.wyu.timetable.net.BulkCourse
import cn.wyu.timetable.net.PortalWeekCalendar

/** 同步写入和冷启动对照共用的来源周次、实际日期转换。 */
object PortalCourseExpansion {
    fun expand(semester: String, bulk: List<BulkCourse>, calendar: PortalWeekCalendar): List<StoredCourse> =
        bulk.flatMap { course -> course.weeks.map { sourceWeek ->
            StoredCourse(
                semester = semester, week = calendar.displayWeek(sourceWeek, course.dayOfWeek),
                dayOfWeek = course.dayOfWeek, periodStart = course.periodStart,
                periodEnd = course.periodEnd, periods = course.periods,
                name = course.name, courseType = course.courseType,
                courseSequence = course.sequenceForWeek(sourceWeek), isRetake = course.isRetake,
                assessmentMethod = course.assessmentMethod, isAttendanceExempt = course.isAttendanceExempt,
                teacher = course.teacher, location = course.location,
                date = calendar.date(sourceWeek, course.dayOfWeek).toString(),
                startTime = course.startTime, endTime = course.endTime, raw = course.raw,
                // 使用接口原周次，修正日期后仍匹配旧行和用户增删改状态。
                identityKey = CourseKeys.sourceIdentity(semester, sourceWeek, course.dayOfWeek,
                    course.periodStart, course.name, course.raw),
                contentHash = CourseKeys.contentHash(course.periodEnd, course.teacher, course.location,
                    course.startTime, course.endTime, course.periods.sorted().joinToString(","),
                    course.courseType, course.isRetake, course.assessmentMethod)
            )
        } }
}
