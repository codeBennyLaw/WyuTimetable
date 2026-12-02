package cn.wyu.timetable.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** 考试状态由实际起止时间决定，剩余天数使用上海日期，不用 24 小时取整。 */
data class ExamPresentation(val phase: Phase, val remainingDays: Long?) {
    enum class Phase(val label: String) { ACTIVE("正在考试"), UPCOMING("待考"), UNSCHEDULED("时间待定"), COMPLETED("已结束") }
    internal data class Timing(val start: Long, val end: Long, val date: LocalDate)

    companion object {
        private val zone = ZoneId.of("Asia/Shanghai")
        internal fun timing(exam: Exam): Timing? = AgendaEvent.from(exam)?.let {
            Timing(it.start, it.end, Instant.ofEpochMilli(it.start).atZone(zone).toLocalDate())
        }

        fun of(exam: Exam, now: Long): ExamPresentation = of(timing(exam), now, Instant.ofEpochMilli(now).atZone(zone).toLocalDate())

        internal fun of(timing: Timing?, now: Long, today: LocalDate): ExamPresentation {
            if (timing == null) return ExamPresentation(Phase.UNSCHEDULED, null)
            val phase = when { timing.end <= now -> Phase.COMPLETED; timing.start <= now -> Phase.ACTIVE; else -> Phase.UPCOMING }
            return ExamPresentation(phase, if (phase == Phase.UPCOMING) ChronoUnit.DAYS.between(today, timing.date) else null)
        }
    }
}
