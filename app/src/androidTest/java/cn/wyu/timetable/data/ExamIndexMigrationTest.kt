package cn.wyu.timetable.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ExamIndexMigrationTest {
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
