package cn.wyu.timetable.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** 考试状态由实际起止时间决定，剩余天数使用上海日期，不用 24 小时取整。 */
data class ExamPresentation(val phase: Phase, val remainingDays: Long?) {
    enum class Phase(val label: String) { ACTIVE("正在考试"), UPCOMING("待考"), UNSCHEDULED("时间待定"), COMPLETED("已结束") }
    companion object {
        private val zone = ZoneId.of("Asia/Shanghai")
        fun of(exam: Exam, now: Long): ExamPresentation {
            val event = AgendaEvent.from(exam) ?: return ExamPresentation(Phase.UNSCHEDULED, null)
            val phase = when { event.end <= now -> Phase.COMPLETED; event.start <= now -> Phase.ACTIVE; else -> Phase.UPCOMING }
            val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
            return ExamPresentation(phase, if (phase == Phase.UPCOMING) ChronoUnit.DAYS.between(today, LocalDate.parse(exam.date)) else null)
        }
    }
}
