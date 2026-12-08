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
            val account = AccountRepository(db)
            account.clearSession()
            assertNull(account.get())
            assertTrue(runCatching { cache.put("owner-b", "GRADES", "late after logout") }.isFailure)
            account.save("owner-a", "测试账号", null, null)
            assertEquals("old", cache.get("owner-a", "GRADES")!!.body)
            account.save("owner-b", "另一账号", null, null)
            assertEquals("new", cache.get("owner-b", "GRADES")!!.body)
        } finally { db.close(); context.deleteDatabase(name) }
    }

    @Test fun identicalRefreshOnlyTouchesTimestampAndReturnsTheSavedTime() {
        val name = "academic-cache-delta-${UUID.randomUUID()}.db"
        try {
            TimetableDb(context, name).use { db ->
                AccountRepository(db).save("fixture", "测试账号", null, null)
                val cache = AcademicReadRepository(db)
                val body = """{"rows":[${List(1000) { """{"name":"课程$it"}""" }.joinToString(",")}]}"""
                val initial = cache.put("fixture", "GRADES", body)
                assertTrue(initial.changed)
                assertEquals(initial.updatedAt, cache.get("fixture", "GRADES")!!.updatedAt)
                val sqlite = db.writableDatabase
                sqlite.execSQL("CREATE TABLE cache_body_writes(id INTEGER)")
                sqlite.execSQL("CREATE TRIGGER audit_cache_body AFTER UPDATE OF body ON academic_read_cache " +
                    "BEGIN INSERT INTO cache_body_writes VALUES (1); END")
                sqlite.execSQL("UPDATE academic_read_cache SET updated_at = 1")
                val identical = cache.put("fixture", "GRADES", body)
                assertFalse(identical.changed)
                assertTrue(identical.updatedAt > 1L)
                assertEquals(AcademicReadRepository.Snapshot(body, identical.updatedAt), cache.get("fixture", "GRADES"))
                val changed = cache.put("fixture", "GRADES", body + "\n")
                assertTrue(changed.changed)
                assertEquals(AcademicReadRepository.Snapshot(body + "\n", changed.updatedAt), cache.get("fixture", "GRADES"))
                sqlite.rawQuery("SELECT count(*) FROM cache_body_writes", null).use {
                    assertTrue(it.moveToFirst()); assertEquals(1, it.getInt(0))
                }
            }
        } finally { context.deleteDatabase(name) }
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
