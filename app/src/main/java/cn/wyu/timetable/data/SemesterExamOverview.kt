package cn.wyu.timetable.data

import cn.wyu.timetable.net.WeekMath
import java.time.LocalDate

/** 本学期按真实日期确定，独立于课表正在查看的学期和日程正在浏览的日期。 */
data class SemesterExamOverview(val semester: String, val exams: List<Exam>, val tags: Map<String, String>) {
    companion object {
        fun create(all: List<Exam>, today: LocalDate, classifications: Map<String, String> = ExamClassification.tags(all)): SemesterExamOverview {
            val semester = WeekMath.defaultSemesterCode(today)
            val current = all.filter { it.semester == semester }.sortedWith(compareBy<Exam> { it.date }.thenBy { it.startTime }.thenBy { it.name })
            return SemesterExamOverview(semester, current, current.mapNotNull { exam -> classifications[exam.id]?.let { exam.id to it } }.toMap())
        }
    }

    enum class State(val label: String) { ACTIVE("正在考试"), UPCOMING("待考"), UNSCHEDULED("时间待定"), COMPLETED("已结束") }
    fun state(exam: Exam, now: Long): State {
        val event = AgendaEvent.from(exam) ?: return State.UNSCHEDULED
        return when {
            event.end <= now -> State.COMPLETED
            event.start <= now -> State.ACTIVE
            else -> State.UPCOMING
        }
    }
}
