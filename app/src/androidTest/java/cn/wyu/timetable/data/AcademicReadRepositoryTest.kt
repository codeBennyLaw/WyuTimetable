package cn.wyu.timetable.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class AcademicReadRepositoryTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun recordsSuccessfulExamRefreshPerSemesterAndOwnerIncludingEmptySnapshots() {
        val name = "exam-refresh-${UUID.randomUUID()}.db"
        val db = TimetableDb(context, name)
        try {
            db.writableDatabase.execSQL("INSERT INTO account(id,username) VALUES(1,'owner-a')")
            val cache = AcademicReadRepository(db)
            ExamRepository(db).replace("202601", emptyList())
            val stamp = cache.get("owner-a", "EXAMS:202601")!!.updatedAt
            assertTrue(stamp > 0); assertNull(cache.get("owner-a", "EXAMS:202502"))
            assertNull(cache.get("owner-b", "EXAMS:202601"))
            ExamRepository(db).all()
            assertEquals(stamp, cache.get("owner-a", "EXAMS:202601")!!.updatedAt)
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun isolatesOwnersAndRejectsLateWritesAfterLogout() {
        val name = "academic-${UUID.randomUUID()}.db"
        val db = TimetableDb(context, name)
        try {
            db.writableDatabase.execSQL("INSERT INTO account(id,username) VALUES(1,'owner-a')")
            val cache = AcademicReadRepository(db)
            cache.put("owner-a", "GRADES", "old")
            assertEquals("old", cache.get("owner-a", "GRADES")!!.body)
            assertNull(cache.get("owner-b", "GRADES"))
            db.writableDatabase.execSQL("UPDATE account SET username='owner-b'")
            assertTrue(runCatching { cache.put("owner-a", "GRADES", "late") }.isFailure)
            assertEquals("old", cache.get("owner-a", "GRADES")!!.body)
            cache.put("owner-b", "GRADES", "new")
            assertEquals("new", cache.get("owner-b", "GRADES")!!.body)
            AccountRepository(db).clearAll()
            assertNull(cache.get("owner-a", "GRADES")); assertNull(cache.get("owner-b", "GRADES"))
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun upgradingVersionEightKeepsCoursesAndAddsOnlyTheReadCache() {
        val name = "academic-upgrade-${UUID.randomUUID()}.db"
        TimetableDb(context, name).use { old ->
            old.writableDatabase.execSQL("INSERT INTO courses(semester,day_of_week,period_start,period_end,name) VALUES('202601',1,1,2,'原有本地课程')")
            old.writableDatabase.execSQL("DROP TABLE academic_read_cache")
            old.writableDatabase.version = 8
        }
        try {
            TimetableDb(context, name).use { upgraded ->
                assertEquals(9, upgraded.writableDatabase.version)
                upgraded.readableDatabase.rawQuery("SELECT name FROM courses", null).use { cursor ->
                    assertTrue(cursor.moveToFirst()); assertEquals("原有本地课程", cursor.getString(0)); assertFalse(cursor.moveToNext())
                }
                assertNull(AcademicReadRepository(upgraded).get("none", "GRADES"))
            }
        } finally { context.deleteDatabase(name) }
    }
}
