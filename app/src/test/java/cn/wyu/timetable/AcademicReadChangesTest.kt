package cn.wyu.timetable

import cn.wyu.timetable.sync.AcademicReadChanges
import org.junit.Assert.*
import org.junit.Test

class AcademicReadChangesTest {
    private fun grades(score: String = "80", retake: Boolean = false) = """{"total":1,"rows":[{"cjdm":"a","xnxqdm":"202601","kcmc":"操作系统","zcj":"$score","xf":3,"sfcx":${if (retake) 1 else 0}}]}"""
    private val empty = """{"total":0,"rows":[]}"""
    @Test fun gradeAdditionRemovalScoreAndRetakeAreAllDetected() {
        assertTrue(AcademicReadChanges.between("GRADES", empty, grades()).single().startsWith("新增："))
        assertTrue(AcademicReadChanges.between("GRADES", grades(), empty).single().startsWith("移除："))
        val score = AcademicReadChanges.between("GRADES", grades(), grades("0")).single()
        assertTrue(score.startsWith("变更：")); assertTrue(score.contains("总评 0"))
        assertTrue(AcademicReadChanges.between("GRADES", grades(), grades(retake = true)).single().contains("重修"))
    }
    @Test fun pendingGradeAndPublishedZeroAreDifferentStates() {
        val pending = grades("0").replace("\"xf\":3", "\"wpj\":1,\"xf\":3")
        assertTrue(AcademicReadChanges.between("GRADES", pending, grades("0")).single().contains("未评教"))
    }
    @Test fun paginationOrderAndUnrelatedPortalFieldsDoNotPrompt() {
        val rows = listOf("""{"cjdm":"a","xnxqdm":"202601","kcmc":"甲","zcj":80}""", """{"cjdm":"b","xnxqdm":"202601","kcmc":"乙","zcj":90}""")
        val first = """{"total":2,"rows":[${rows.joinToString(",")}]}"""
        val second = """{"total":2,"rows":[${rows.reversed().joinToString(",")}],"requestId":"new"}"""
        assertTrue(AcademicReadChanges.between("GRADES", first, second).isEmpty())
        assertEquals(AcademicReadChanges.fingerprint("GRADES", first), AcademicReadChanges.fingerprint("GRADES", second))
    }
    @Test fun fitnessResultScoreAndOverallGradeChangesAreAllDetected() {
        val before = """{"total":1,"rows":[{"xnmc":"2026","zcj":80,"djmc":"良好","p1000":"4′20″","p1000Score":70}],"columns":{"p1000":"1000米跑成绩","p1000Score":"1000米跑评分"}}"""
        for (after in listOf(before.replace("4′20″", "4′10″"), before.replace(":70", ":75"), before.replace("良好", "优秀"))) {
            assertTrue(AcademicReadChanges.between("FITNESS", before, after).single().startsWith("变更："))
        }
        assertTrue(AcademicReadChanges.between("FITNESS", before, empty).single().startsWith("移除："))
        assertTrue(AcademicReadChanges.between("FITNESS", empty, before).single().startsWith("新增："))
    }
    @Test fun incompleteAndInvalidResponsesCannotBecomeRemovalSnapshots() {
        for (body in listOf("""{"total":1,"rows":[]}""", "<html>login</html>"))
            assertTrue(runCatching { AcademicReadChanges.between("GRADES", grades(), body) }.isFailure)
    }

    @Test fun fitnessSemesterCodeChangesThatAffectCardOrderTriggerAnUpdate() {
        val before = """{"total":1,"rows":[{"xnmc":"2025-2026学年","zcj":80,"xnxqdm":"202501"}]}"""
        val after = before.replace("202501", "202502")
        val change = AcademicReadChanges.between("FITNESS", before, after).single()
        assertTrue(change.contains("2025-2026学年第一学期"))
        assertTrue(change.contains("2025-2026学年第二学期"))
    }
}
