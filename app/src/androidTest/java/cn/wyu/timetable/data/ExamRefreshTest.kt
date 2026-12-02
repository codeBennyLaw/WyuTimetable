package cn.wyu.timetable.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ExamRefreshTest {
    @Test fun savesEachSuccessfulSemesterAndPreservesFailedOrLateSnapshots() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "exam-refresh-${UUID.randomUUID()}.db"
        fun exam(semester: String, title: String) = Exam(semester, semester, title, "", "2026-12-03", "09:00", "11:00")
        try {
            TimetableDb(context, name).use { db ->
                db.writableDatabase.execSQL("INSERT INTO account(id,username) VALUES(1,'owner-a')")
                val exams = ExamRepository(db)
                val retained = exam("202502", "旧安排")
                exams.replace("202502", listOf(retained))
                exams.replace("202501", listOf(exam("202501", "已移除安排")))
                val result = exams.refreshSemesters("owner-a", listOf("202601", "202502", "202501")) {
                    when (it) {
                        "202502" -> error("响应不完整")
                        "202501" -> emptyList()
                        else -> listOf(exam(it, "新安排"))
                    }
                }
                assertEquals(setOf("202601", "202501"), result.changed)
                assertEquals(setOf("202502"), result.failures.keys)
                assertEquals(2, result.refreshed)
                assertEquals(listOf(retained), exams.forSemester("202502"))
                assertEquals("新安排", exams.forSemester("202601").single().name)
                assertTrue(exams.forSemester("202501").isEmpty())
                val late = runCatching {
                    exams.refreshSemesters("owner-a", listOf("202601")) {
                        db.writableDatabase.execSQL("UPDATE account SET username='owner-b' WHERE id=1")
                        listOf(exam(it, "过期响应"))
                    }
                }
                assertTrue(late.isFailure)
                assertTrue(exams.all().isEmpty())
                db.writableDatabase.execSQL("UPDATE account SET username='owner-a' WHERE id=1")
                assertEquals("新安排", exams.forSemester("202601").single().name)
            }
        } finally { context.deleteDatabase(name) }
    }
}
