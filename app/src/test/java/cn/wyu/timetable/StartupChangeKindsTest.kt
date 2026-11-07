package cn.wyu.timetable

import cn.wyu.timetable.data.Exam
import cn.wyu.timetable.net.ExamParser
import cn.wyu.timetable.sync.ColdStartScheduleCheck
import cn.wyu.timetable.sync.ExamChanges
import org.junit.Assert.*
import org.junit.Test

class StartupChangeKindsTest {
    private val kept = "保留课程 · 2026-11-10 08:15-09:50 · A101"
    private val old = "数据库 · 2026-11-10 10:10-11:45 · A101"
    private val revised = "数据库 · 2026-11-10 10:10-11:45 · A102"
    private val exam = Exam("database", "202601", "数据库", "期末考试", "2027-01-04", "08:15", "09:50", "A101")

    @Test fun newCourseIsReportedAsAnAddition() {
        assertEquals(listOf("新增：$old"), ColdStartScheduleCheck.describeChanges(
            mapOf("kept" to kept), mapOf("kept" to kept, "new" to old)))
    }

    @Test fun removedCourseUsesItsPreviousDetailsWithoutRemovingUnchangedCourses() {
        assertEquals(listOf("取消：$old"), ColdStartScheduleCheck.describeChanges(
            mapOf("kept" to kept, "removed" to old), mapOf("kept" to kept)))
    }

    @Test fun modifiedCourseShowsBeforeAndAfterWithoutBecomingAnAdditionOrCancellation() {
        assertEquals(listOf("变更：$old → $revised"), ColdStartScheduleCheck.describeChanges(
            mapOf("course" to old), mapOf("course" to revised)))
    }

    @Test fun courseAdditionsCancellationsAndChangesCanCoexist() {
        assertEquals(listOf("新增：$kept", "取消：$old", "变更：$old → $revised"),
            ColdStartScheduleCheck.describeChanges(mapOf("removed" to old, "changed" to old, "kept" to kept),
                mapOf("added" to kept, "changed" to revised, "kept" to kept)))
    }

    @Test fun newAndRemovedExamsAreReportedSeparately() {
        val added = ExamChanges.between(emptyList(), listOf(exam))
        assertEquals(listOf(exam), added.added)
        assertTrue(added.changed.isEmpty() && added.removed.isEmpty())
        assertTrue(added.summary().startsWith("新增："))
        val removed = ExamChanges.between(listOf(exam), emptyList())
        assertEquals(listOf(exam), removed.removed)
        assertTrue(removed.added.isEmpty() && removed.changed.isEmpty())
        assertTrue(removed.summary().startsWith("取消："))
    }

    @Test fun examAdditionsCancellationsAndChangesCanCoexist() {
        val removed = exam.copy(id = "removed", name = "操作系统")
        val added = exam.copy(id = "added", name = "软件工程")
        val changed = exam.copy(location = "A102")
        val result = ExamChanges.between(listOf(exam, removed), listOf(changed, added))
        assertEquals(listOf(added), result.added)
        assertEquals(listOf(changed), result.changed)
        assertEquals(listOf(removed), result.removed)
        assertEquals(listOf("新增", "变更", "取消"), result.summary().lines().map { it.substringBefore("：") })
    }

    @Test fun validEmptyExamResponseCanCancelTheLastExamButInvalidResponsesCannot() {
        val empty = ExamParser.decode("""{"total":0,"rows":[]}""", "202601")
        assertEquals(listOf(exam), ExamChanges.between(listOf(exam), empty).removed)
        for (body in listOf("""{"code":-1,"total":0,"rows":[]}""", """{"total":1,"rows":[]}""", "{}")) {
            assertThrows(IllegalArgumentException::class.java) { ExamParser.decode(body, "202601") }
        }
    }

    @Test fun identicalCourseAndExamSnapshotsHaveNoChanges() {
        assertTrue(ColdStartScheduleCheck.describeChanges(mapOf("course" to old), mapOf("course" to old)).isEmpty())
        assertFalse(ExamChanges.between(listOf(exam), listOf(exam.copy(raw = "different serialization"))).hasChanges)
    }

    @Test fun dailyScheduleComparisonDetectsTeacherOnlyChangesInItsActualRowFormat() {
        val before = ColdStartScheduleCheck.row("数据库", "2026-11-10", "10:10", "11:45", "A101", "原教师")
        val after = ColdStartScheduleCheck.row("数据库", "2026-11-10", "10:10", "11:45", "A101", "新教师")
        val result = ColdStartScheduleCheck.describeChanges(mapOf("same-course" to before), mapOf("same-course" to after))
        assertEquals(listOf("变更：$before → $after"), result)
        assertTrue(result.single().contains("原教师"))
        assertTrue(result.single().contains("新教师"))
    }
}
