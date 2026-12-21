package cn.wyu.timetable

import cn.wyu.timetable.data.AcademicRecordRow
import cn.wyu.timetable.data.ExamPresentation
import cn.wyu.timetable.net.AcademicContent
import cn.wyu.timetable.net.GradeRecord
import cn.wyu.timetable.ui.academic.AcademicCardPresentation
import org.junit.Assert.*
import org.junit.Test

class SemesterMarkerTest {
    private val ended = ExamPresentation(ExamPresentation.Phase.COMPLETED, null)

    @Test fun creditUsesDeclaredSemesterBeforeItsApplicationDate() {
        val credit = AcademicContent.credits("""{"total":1,"rows":[{"xmmc":"项目","xnxqdm":"202401","cjsj":"2025-04-12","rdxf":1,"shztmc":"审核通过"}]}""").single()
        assertEquals("202401", credit.semesterCode)
        assertFalse(credit.semesterInferred)
        val card = AcademicCardPresentation.create(AcademicRecordRow("项目", credit = credit), ended) { it }
        assertEquals("202401", card.semester?.code)
        assertFalse(card.semester!!.inferred)
    }

    @Test fun namedCreditSemesterAlsoTakesPriorityOverApplicationDate() {
        val credit = AcademicContent.credits("""{"total":1,"rows":[{"xmmc":"项目","xnxqmc":"2024-2025-3","cjsj":"2026-12-20"}]}""").single()
        assertEquals("202403", credit.semesterCode)
        assertFalse(credit.semesterInferred)
    }

    @Test fun missingCreditSemesterUsesApplicationDateAndIsMarkedAsInferred() {
        val credit = AcademicContent.credits("""{"total":1,"rows":[{"xmmc":"项目","cjsj":"2025-04-12","lastshsj":"2026-12-20","rdxf":1,"shztmc":"审核通过"}]}""").single()
        assertEquals("202402", credit.semesterCode)
        val card = AcademicCardPresentation.create(AcademicRecordRow("项目", credit = credit), ended) { it }
        assertTrue(card.semester!!.inferred)
        assertTrue(card.semester!!.description.startsWith("申报学期"))
        assertTrue(card.footer.contains("审核日期 2026-12-20"))
    }

    @Test fun creditWithoutSemesterOrApplicationDateDoesNotInventOne() {
        val credit = AcademicContent.credits("""{"total":1,"rows":[{"xmmc":"项目","lastshsj":"2026-12-20"}]}""").single()
        assertNull(AcademicCardPresentation.create(AcademicRecordRow("项目", credit = credit), ended) { it }.semester)
    }

    @Test fun gradeSemesterIsSeparateFromCategoryAndCanBeHiddenBySingleSemesterScope() {
        val grade = GradeRecord("g", "202401", "课程", "80", "2", "3", "必修", false)
        val row = AcademicRecordRow("课程", grade = grade)
        val all = AcademicCardPresentation.create(row, ended) { "2024-2025学年第一学期" }
        assertEquals("202401", all.semester?.code)
        assertEquals("必修", all.footer)
        assertNull(AcademicCardPresentation.create(row, ended) { null }.semester)
    }
}
