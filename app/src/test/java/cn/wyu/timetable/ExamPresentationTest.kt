package cn.wyu.timetable

import cn.wyu.timetable.data.Exam
import cn.wyu.timetable.data.ExamPresentation
import cn.wyu.timetable.data.ExamPresentation.Phase
import org.junit.Assert.*
import org.junit.Test
import java.time.ZonedDateTime

class ExamPresentationTest {
    private val exam = Exam("sample", "202601", "考试", "", "2026-11-13", "09:00", "11:00")
    private fun at(value: String) = ZonedDateTime.parse(value + "+08:00[Asia/Shanghai]").toInstant().toEpochMilli()
    @Test fun usesShanghaiCalendarDaysRatherThanFullTwentyFourHours() {
        assertEquals(1L, ExamPresentation.of(exam, at("2026-11-12T23:59:00")).remainingDays)
        assertEquals(0L, ExamPresentation.of(exam, at("2026-11-13T00:01:00")).remainingDays)
    }
    @Test fun separatesUpcomingActiveAndCompletedAtExactBoundaries() {
        assertEquals(Phase.UPCOMING, ExamPresentation.of(exam, at("2026-11-13T08:59:59")).phase)
        assertEquals(Phase.ACTIVE, ExamPresentation.of(exam, at("2026-11-13T09:00:00")).phase)
        assertEquals(Phase.COMPLETED, ExamPresentation.of(exam, at("2026-11-13T11:00:00")).phase)
        assertNull(ExamPresentation.of(exam, at("2026-11-13T11:00:00")).remainingDays)
    }
    @Test fun missingTimeStaysUnscheduledInsteadOfBeingCountedAsCompleted() {
        assertEquals(Phase.UNSCHEDULED, ExamPresentation.of(exam.copy(startTime = ""), at("2026-11-14T12:00:00")).phase)
    }
}
