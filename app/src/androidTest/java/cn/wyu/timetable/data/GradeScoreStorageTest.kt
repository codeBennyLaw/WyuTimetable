package cn.wyu.timetable.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.net.GradeRecord
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GradeScoreStorageTest {
    @Test fun editsSurviveReopenAndRefreshAndRemainAccountScoped() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "grade-score-${java.util.UUID.randomUUID()}.db"
        val row = AcademicRecordRow("课程", semester = "202601", grade = GradeRecord("grade-1", "202601", "课程", "70", "3", "2", "必修", false))
        try {
            TimetableDb(context, name).use { db ->
                GradeScoreEdits(PrefsRepository(db)).save("A", row, "95")
            }
            TimetableDb(context, name).use { db ->
                val edits = GradeScoreEdits(PrefsRepository(db))
                val refreshed = row.copy(grade = row.grade!!.copy(score = "75"))
                assertEquals("95", edits.apply("A", refreshed).grade!!.score)
                assertEquals("75", edits.apply("B", refreshed).grade!!.score)
                assertFalse(edits.apply(null, refreshed).localScore)
                edits.save("A", row, "")
                assertFalse(GradePresentation.isPublished(edits.apply("A", row).grade!!))
                edits.restore("A", row)
                assertEquals("75", edits.apply("A", refreshed).grade!!.score)
                assertFalse(edits.apply("A", refreshed).localScore)
                val examOnly = AcademicRecordRow("只有安排", semester = "202601", exam = Exam("exam-1", "202601", "只有安排", "", "2026-01-01", "09:00", "10:00"))
                edits.save("A", examOnly, "88")
                assertEquals("88", edits.apply("A", examOnly).grade!!.score)
            }
        } finally { context.deleteDatabase(name) }
    }
}
