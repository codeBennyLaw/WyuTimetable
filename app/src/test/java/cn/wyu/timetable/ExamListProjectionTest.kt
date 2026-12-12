package cn.wyu.timetable

import cn.wyu.timetable.data.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class ExamListProjectionTest {
    private val today = LocalDate.of(2026, 12, 13)
    private val now = today.atTime(10, 0).atZone(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli()

    private fun exam(name: String, semester: String, date: String, start: String = "09:00", end: String = "11:00"): AcademicRecordRow {
        val exam = Exam(name, semester, name, "", date, start, end, "")
        return AcademicRecordRow(name, semester = semester, exam = exam, timing = ExamPresentation.timing(exam))
    }

    @Test fun searchAndSemesterOnlyRestrictCompletedRecords() {
        val upcoming = exam("跨学期待考", "202701", "2026-12-14")
        val active = exam("跨学期进行中", "202501", "2026-12-13")
        val ended = exam("本学期结束", "202601", "2026-12-12")
        val other = exam("旧学期结束", "202501", "2026-12-12")
        val projection = ExamListProjection.create(listOf(upcoming, active, ended, other), listOf(ended, other), "202601", now, today)
        assertEquals(listOf(ended), projection.completed)
        assertTrue(projection.hasMatchesInOtherSemesters)
        assertEquals(listOf(active, upcoming, ended), projection.rows(projection.completed).filter { it.section == null })
        assertEquals(listOf(ExamPresentation.Phase.ACTIVE, ExamPresentation.Phase.UPCOMING, ExamPresentation.Phase.COMPLETED),
            projection.rows(projection.completed).mapNotNull { it.section })
    }

    @Test fun emptyMatchesKeepUpcomingAndAllSemestersIncludeGradeOnlyRows() {
        val upcoming = exam("待考", "202701", "2026-12-14")
        val grade = AcademicRecordRow("只有成绩", semester = "202501")
        val unknown = exam("时间待定", "202601", "")
        val rows = listOf(upcoming, grade, unknown)
        val empty = ExamListProjection.create(rows, emptyList(), "202601", now, today)
        assertTrue(empty.completed.isEmpty())
        assertFalse(empty.hasMatchesInOtherSemesters)
        assertEquals(listOf(upcoming, unknown), empty.rows(emptyList()).filter { it.section == null })
        val all = ExamListProjection.create(rows, rows, "", now, today)
        assertEquals(listOf(grade), all.completed)
        assertFalse(all.hasMatchesInOtherSemesters)
    }

    @Test fun expandingCompletedSearchKeepsUpcomingTextAndOtherSections() {
        val upcoming = exam("待考课程", "202701", "2026-12-14")
        val scheduled = exam("本学期待定", "202601", "")
        val other = exam("旧学期待定", "202501", "")
        val ended = exam("旧学期已结束", "202501", "2026-12-01")
        val rows = listOf(upcoming, scheduled, other, ended)
        val current = ExamListProjection.create(rows, listOf(ended), "202601", now, today)
        val expanded = ExamListProjection.create(rows, listOf(ended), "202601", now, today, completedSemester = "")
        fun prefix(projection: ExamListProjection) = projection.rows(projection.completed)
            .takeWhile { it.section != ExamPresentation.Phase.COMPLETED }
        assertEquals(prefix(current), prefix(expanded))
        assertEquals("待考", prefix(expanded).first().title)
        assertEquals("1 场", prefix(expanded).first().value)
        assertEquals(listOf(ended), expanded.completed)
        assertFalse(prefix(expanded).contains(other))
    }
}
