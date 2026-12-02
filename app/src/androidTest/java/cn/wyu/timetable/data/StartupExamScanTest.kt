package cn.wyu.timetable.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.sync.StartupChangeScanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class StartupExamScanTest {
    @Test fun completedSemestersStayCheckedWhileFailedSemestersCanRetry() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = "exam-scan-${UUID.randomUUID()}.db"
        val date = "2099-12-01"
        val owner = "test-student"
        val semesters = listOf("209901", "209902", "209903")
        val (unchanged, changed, unavailable) = semesters
        val exam = Exam("test-exam", changed, "测试课程", "期末", date, "09:00", "10:00")
        val requests = mutableListOf<String>()
        try {
            TimetableDb(context, database).use { db ->
                val prefs = PrefsRepository(db)
                fun scan(offline: Boolean) = StartupChangeScanner.scanExams(
                    semesters, owner, date, prefs, local = { emptyList() }, remote = { semester ->
                        requests += semester
                        if (semester == unavailable && offline) error("测试网络失败")
                        listOf(exam).filter { it.semester == semester }
                    }, currentOwner = { owner }
                )

                val snapshots = scan(offline = true)
                assertEquals(semesters, requests)
                assertEquals(listOf(changed), snapshots.map { it.semester })
                assertEquals(date, prefs.getString(StartupChangeScanner.examCheckedKey(owner, unchanged)))
                assertTrue(prefs.getString(StartupChangeScanner.examCheckedKey(owner, changed)).isEmpty())
                assertTrue(prefs.getString(StartupChangeScanner.examCheckedKey(owner, unavailable)).isEmpty())

                prefs.putString("ignoredExams:$changed", snapshots.single().fingerprint)
                prefs.putString(StartupChangeScanner.examCheckedKey(owner, changed), date)
                requests.clear()

                assertTrue(scan(offline = false).isEmpty())
                assertEquals(listOf(unavailable), requests)
                assertEquals(date, prefs.getString(StartupChangeScanner.examCheckedKey(owner, unavailable)))
            }
        } finally {
            context.deleteDatabase(database)
        }
    }
}
