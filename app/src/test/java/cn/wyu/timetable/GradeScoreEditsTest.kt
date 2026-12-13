package cn.wyu.timetable

import cn.wyu.timetable.data.GradeScoreEdits
import org.junit.Assert.*
import org.junit.Test

class GradeScoreEditsTest {
    @Test fun longPressTargetsScoresAndPlaceholdersButNotExamCountdowns() {
        val exam = cn.wyu.timetable.data.Exam("exam", "202601", "课程", "", "2026-12-20", "09:00", "11:00")
        val pending = cn.wyu.timetable.data.AcademicRecordRow("课程", semester = "202601", exam = exam)
        val upcoming = cn.wyu.timetable.data.ExamPresentation(cn.wyu.timetable.data.ExamPresentation.Phase.UPCOMING, 3)
        val ended = upcoming.copy(phase = cn.wyu.timetable.data.ExamPresentation.Phase.COMPLETED)
        val grade = cn.wyu.timetable.net.GradeRecord("grade", "202601", "课程", "90", "3", "4", "", false)
        fun content(row: cn.wyu.timetable.data.AcademicRecordRow, state: cn.wyu.timetable.data.ExamPresentation) =
            cn.wyu.timetable.ui.academic.AcademicCardPresentation.create(row, state) { null }
        assertFalse(content(pending, upcoming).editableScore)
        assertTrue(content(pending, ended).editableScore)
        assertTrue(content(pending.copy(grade = grade), upcoming).editableScore)
        assertTrue(content(pending.copy(exam = null, grade = grade.copy(score = "")), ended).editableScore)
    }

    @Test fun acceptsUnpublishedScoresNumbersAndGradeNames() {
        listOf("", "  ", "0", "100", "89.5", "优秀", "不及格", "通过").forEach {
            assertNull(it, GradeScoreEdits.validationError(it))
        }
        listOf("-1", "100.1", "NaN", "Infinity", "成绩", "--").forEach {
            assertNotNull(it, GradeScoreEdits.validationError(it))
        }
    }
}
