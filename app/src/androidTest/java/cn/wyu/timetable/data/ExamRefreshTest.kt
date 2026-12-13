package cn.wyu.timetable.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.net.HttpEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ExamRefreshTest {
    @Test fun cancellationRollsBackStagedExamsAndGradesTogether() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "exam-cancel-${UUID.randomUUID()}.db"
        val owner = "owner-a"
        val old = listOf(Exam("first", "202601", "旧考场", "", "2026-12-03", "09:00", "11:00"))
        try {
            TimetableDb(context, name).use { db ->
                db.writableDatabase.execSQL("INSERT INTO account(id,username) VALUES(1,'owner-a')")
                val exams = ExamRepository(db)
                val records = AcademicReadRepository(db)
                exams.replace("202601", old)
                records.put(owner, "GRADES", "旧成绩")
                val originalGrades = records.get(owner, "GRADES")
                val staged = exams.fetchSemesters(owner, listOf("202601", "202502")) { semester ->
                    listOf(Exam(semester, semester, "新考试", "", "2026-12-04", "09:00", "11:00"))
                }
                assertEquals(old, exams.all())
                val refresh = cn.wyu.timetable.sync.RefreshCancellation()
                val interrupted = runCatching {
                    refresh.run {
                        db.withTransaction {
                            exams.applyRefresh(owner, staged)
                            records.put(owner, "GRADES", "新成绩")
                            assertTrue(refresh.cancel())
                            refresh.seal()
                        }
                    }
                }
                assertTrue(interrupted.exceptionOrNull() is java.util.concurrent.CancellationException)
                assertEquals(old, exams.all())
                assertEquals(originalGrades, records.get(owner, "GRADES"))

                val next = cn.wyu.timetable.sync.RefreshCancellation()
                next.run {
                    db.withTransaction {
                        exams.applyRefresh(owner, staged)
                        records.put(owner, "GRADES", "新成绩")
                        next.seal()
                    }
                }
                assertEquals(2, exams.all().size)
                assertEquals("新成绩", records.get(owner, "GRADES")?.body)
                assertTrue("已提交结果不能再被旧的停止操作清除", !next.cancel())
            }
        } finally { context.deleteDatabase(name) }
    }

    @Test fun expiredSessionStopsRemainingSemestersWithoutReplacingTheirCachedRows() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "exam-expiry-${UUID.randomUUID()}.db"
        fun exam(semester: String, title: String) = Exam(semester, semester, title, "", "2026-12-03", "09:00", "11:00")
        try {
            TimetableDb(context, name).use { db ->
                db.writableDatabase.execSQL("INSERT INTO account(id,username) VALUES(1,'owner-a')")
                val exams = ExamRepository(db)
                val semesters = listOf("202601", "202502", "202501")
                semesters.forEach { exams.replace(it, listOf(exam(it, "缓存安排"))) }
                val visited = mutableListOf<String>()
                val result = exams.refreshSemesters("owner-a", semesters) { semester ->
                    visited += semester
                    if (semester == "202502") throw HttpEngine.SessionExpired("登录失效")
                    listOf(exam(semester, "最新安排"))
                }
                assertEquals(listOf("202601", "202502"), visited)
                assertEquals(setOf("202601"), result.changed)
                assertTrue(result.failures.getValue("202502") is HttpEngine.SessionExpired)
                assertEquals("最新安排", exams.forSemester("202601").single().name)
                assertEquals("缓存安排", exams.forSemester("202502").single().name)
                assertEquals("缓存安排", exams.forSemester("202501").single().name)
            }
        } finally { context.deleteDatabase(name) }
    }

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
