package cn.wyu.timetable.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ExamIndexMigrationTest {
    @Test fun refreshWritesOnlyChangedExamsAndRollsBackInvalidSnapshots() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "exam-delta-${UUID.randomUUID()}.db"
        val exam = Exam("unchanged", "202601", "样例考试", "期末考试", "2027-01-04", "08:15", "09:50")
        try {
            TimetableDb(context, name).use { db ->
                val account = AccountRepository(db)
                val exams = ExamRepository(db)
                account.save("fixture-B", "另一账号", null, null)
                exams.replace(exam.semester, listOf(exam.copy(location = "B 教室")))
                account.save("fixture-A", "测试账号", null, null)
                val unchanged = (1..100).map { exam.copy(id = "unchanged-$it") }
                val moved = exam.copy(id = "moved", date = "2027-01-05", seat = "1")
                val removed = exam.copy(id = "removed", date = "2027-01-06")
                val added = exam.copy(id = "added", date = "2027-01-08")
                exams.replace(exam.semester, unchanged + moved + removed)
                exams.replace("202602", listOf(exam.copy(id = "other-term", semester = "202602")))
                db.writableDatabase.execSQL("CREATE TABLE exam_writes(action TEXT, id TEXT)")
                for (operation in listOf("INSERT", "UPDATE", "DELETE")) {
                    val row = if (operation == "DELETE") "old" else "new"
                    db.writableDatabase.execSQL("CREATE TRIGGER audit_$operation AFTER $operation ON exams " +
                        "BEGIN INSERT INTO exam_writes VALUES ('$operation', $row.id); END")
                }
                val fresh = unchanged + moved.copy(date = "2027-01-07", seat = "2") + added
                val changed = exams.refreshSemesters("fixture-A", listOf(exam.semester)) { fresh }
                assertEquals(setOf("2027-01-05", "2027-01-06", "2027-01-07", "2027-01-08"), changed.dates)
                assertEquals(fresh.toSet(), exams.forSemester(exam.semester).toSet())
                assertTrue(exams.replaceWithDates(exam.semester, fresh).isEmpty())
                // 主键冲突发生于取消和改期写入之后，整个学期必须回滚。
                val invalid = listOf(moved.copy(date = "2027-01-09"), exam.copy(id = "other-term"))
                assertTrue(exams.refreshSemesters("fixture-A", listOf(exam.semester)) { invalid }.failures.isNotEmpty())
                assertEquals(fresh.toSet(), exams.forSemester(exam.semester).toSet())
                val writes = db.readableDatabase.rawQuery("SELECT action, id FROM exam_writes ORDER BY rowid", null).use {
                    buildList { while (it.moveToNext()) add(it.getString(0) to it.getString(1)) }
                }
                assertEquals(listOf("DELETE" to removed.id, "UPDATE" to moved.id, "INSERT" to added.id), writes)
                account.save("fixture-B", "另一账号", null, null)
                assertEquals(listOf(exam.copy(location = "B 教室")), exams.forSemester(exam.semester))
            }
        } finally { context.deleteDatabase(name) }
    }

    @Test fun upgradeFrom11PreservesExamRowsAndUsesDateIndexes() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "exam-index-${UUID.randomUUID()}.db"
        val exam = Exam("fixture", "202601", "样例考试", "期末考试", "2027-01-04", "08:15", "09:50", "样例教室", "06")
        try {
            TimetableDb(context, name).use { db ->
                AccountRepository(db).save("fixture", "测试账号", null, null)
                ExamRepository(db).replace(exam.semester, listOf(exam))
                db.writableDatabase.apply {
                    execSQL("DROP INDEX idx_exams_owner_date")
                    execSQL("DROP INDEX idx_exams_owner_sem_date")
                    execSQL("CREATE INDEX idx_exams_date ON exams(date)")
                    version = 11
                }
            }
            TimetableDb(context, name).use { db ->
                assertEquals(12, db.readableDatabase.version)
                val exams = ExamRepository(db)
                assertEquals(listOf(exam), exams.between("2027-01-01", "2027-01-10"))
                assertEquals(listOf(exam), exams.forSemesterBetween(exam.semester, "2027-01-01", "2027-01-10"))
                fun plan(semester: Boolean): String {
                    val bySemester = if (semester) " AND semester = ?" else ""
                    val dates = arrayOf("2027-01-01", "2027-01-10")
                    val args = if (semester) arrayOf(exam.semester) + dates else dates
                    return db.readableDatabase.rawQuery("EXPLAIN QUERY PLAN SELECT * FROM exams " +
                        "WHERE owner = ${TimetableDb.CURRENT_OWNER}$bySemester AND date BETWEEN ? AND ? " +
                        "ORDER BY date, start_time, name", args).use { rows ->
                        buildList { while (rows.moveToNext()) add(rows.getString(3)) }.joinToString("\n")
                    }
                }
                val datePlan = plan(false)
                val semesterPlan = plan(true)
                assertTrue(datePlan, "idx_exams_owner_date" in datePlan)
                assertTrue(semesterPlan, "idx_exams_owner_sem_date" in semesterPlan)
            }
        } finally { context.deleteDatabase(name) }
    }
}
