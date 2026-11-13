package cn.wyu.timetable

import cn.wyu.timetable.data.Exam
import cn.wyu.timetable.data.ExamResultOrdering
import cn.wyu.timetable.data.GradeSort
import cn.wyu.timetable.net.GradeRecord
import org.junit.Assert.*
import org.junit.Test

class ExamResultOrderingTest {
    private data class Item(override val title: String, override val semester: String = "202601",
        override val exam: Exam? = null, override val grade: GradeRecord? = null) : ExamResultOrdering.Item
    private fun dated(name: String, date: String, time: String = "09:00") = Item(name,
        exam = Exam(name, "202601", name, "", date, time, "11:00", ""))

    @Test fun timeOrdersActualExamDatesAndStartTimesInBothDirections() {
        val first = dated("较早", "2026-06-01")
        val second = dated("同日早场", "2026-06-10", "08:00")
        val third = dated("同日晚场", "2026-06-10", "14:30")
        val records = listOf(third, first, second)
        assertEquals(listOf(first, second, third), ExamResultOrdering.sorted(records, GradeSort.TIME_ASC))
        assertEquals(listOf(third, second, first), ExamResultOrdering.sorted(records, GradeSort.TIME_DESC))
    }

    @Test fun missingDatesRemainAfterKnownDatesAndUseSemesterWithoutInventingDates() {
        val dated = dated("已知日期", "2026-06-01")
        val old = Item("旧学期", "202501")
        val recent = Item("新学期", "202601")
        val invalid = dated("无效日期", "bad")
        assertEquals(listOf(dated, old), ExamResultOrdering.sorted(listOf(old, dated), GradeSort.TIME_ASC))
        assertEquals(listOf(dated, recent, old), ExamResultOrdering.sorted(listOf(old, recent, dated), GradeSort.TIME_DESC))
        assertEquals(dated, ExamResultOrdering.sorted(listOf(invalid, dated), GradeSort.TIME_ASC).first())
    }

    @Test fun scoreZeroIsKnownAndUnpublishedScoresRemainLastInBothDirections() {
        fun item(name: String, score: String) = Item(name,
            grade = GradeRecord(name, "202601", name, score, "", "", "", false))
        val zero = item("零分", "0"); val high = item("高分", "90"); val unknown = item("待公布", "")
        assertEquals(listOf(zero, high, unknown), ExamResultOrdering.sorted(listOf(unknown, high, zero), GradeSort.SCORE_ASC))
        assertEquals(listOf(high, zero, unknown), ExamResultOrdering.sorted(listOf(unknown, high, zero), GradeSort.SCORE_DESC))
    }
}
