package cn.wyu.timetable.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.sync.AcademicChangeSnapshot
import cn.wyu.timetable.sync.AcademicDataSync
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.SECONDS

@RunWith(AndroidJUnit4::class)
class AcademicDataSyncTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun withDb(block: (TimetableDb, AcademicReadRepository) -> Unit) {
        val name = "academic-apply-${UUID.randomUUID()}.db"
        val db = TimetableDb(context, name)
        try {
            db.writableDatabase.execSQL("INSERT INTO account(id,username) VALUES(1,'fixture')")
            block(db, AcademicReadRepository(db))
        } finally { db.close(); context.deleteDatabase(name) }
    }
    private fun snapshot(cache: AcademicReadRepository, kind: String, body: String) = AcademicChangeSnapshot(
        "fixture", kind, cache.get("fixture", kind), body, listOf("变更：样例"), "new")

    @Test fun appliesBothSourcesAndPreservesLocalCourseEdits() = withDb { db, cache ->
        db.writableDatabase.execSQL("INSERT INTO courses(semester,day_of_week,period_start,period_end,name,user_state) VALUES('202601',1,1,2,'本地编辑课程','edited')")
        cache.put("fixture", "GRADES", "grade-old"); cache.put("fixture", "FITNESS", "fitness-old")
        AcademicDataSync.apply(listOf(snapshot(cache, "GRADES", "grade-new"), snapshot(cache, "FITNESS", "fitness-new")), "2026-11-13", db)
        assertEquals("grade-new", cache.get("fixture", "GRADES")!!.body)
        assertEquals("fitness-new", cache.get("fixture", "FITNESS")!!.body)
        db.readableDatabase.rawQuery("SELECT name,user_state FROM courses", null).use {
            assertTrue(it.moveToFirst()); assertEquals("本地编辑课程", it.getString(0)); assertEquals("edited", it.getString(1))
        }
        assertEquals("2026-11-13", PrefsRepository(db).getString("academicChecked:GRADES:fixture"))
    }
    @Test fun rejectsEntireBatchWhenOneSourceWasRefreshedAfterComparison() = withDb { db, cache ->
        cache.put("fixture", "GRADES", "grade-old"); cache.put("fixture", "FITNESS", "fitness-old")
        val snapshots = listOf(snapshot(cache, "GRADES", "daily-grade"), snapshot(cache, "FITNESS", "daily-fitness"))
        cache.put("fixture", "FITNESS", "newer-manual-refresh")
        assertTrue(runCatching { AcademicDataSync.apply(snapshots, "2026-11-13", db) }.isFailure)
        assertEquals("grade-old", cache.get("fixture", "GRADES")!!.body)
        assertEquals("newer-manual-refresh", cache.get("fixture", "FITNESS")!!.body)
        assertEquals("", PrefsRepository(db).getString("academicChecked:GRADES:fixture"))
    }
    @Test fun rejectsSnapshotAfterAccountSwitch() = withDb { db, cache ->
        cache.put("fixture", "GRADES", "old")
        val snapshot = snapshot(cache, "GRADES", "stale")
        db.writableDatabase.execSQL("UPDATE account SET username='other-fixture'")
        assertTrue(runCatching { AcademicDataSync.apply(listOf(snapshot), "2026-11-13", db) }.isFailure)
        assertEquals("old", cache.get("fixture", "GRADES")!!.body); assertNull(cache.get("other-fixture", "GRADES"))
    }

    @Test fun concurrentSettingsWriteAndAcademicCommitFinishAndRollbackStaysOutOfCache() = withDb { db, cache ->
        val marker = "academicChecked:GRADES:fixture"
        val prefs = PrefsRepository(db)
        val snapshot = snapshot(cache, "GRADES", "new")
        assertEquals("", prefs.getString(marker))
        val pool = Executors.newFixedThreadPool(2)
        val sqliteLocked = CountDownLatch(1)
        val settingsWriting = CountDownLatch(1)
        try {
            val acad = pool.submit {
                db.withTransaction {
                    sqliteLocked.countDown()
                    check(settingsWriting.await(3, SECONDS))
                    AcademicDataSync.apply(listOf(snapshot), "2026-12-02", db)
                }
            }
            val settings = pool.submit {
                check(sqliteLocked.await(3, SECONDS))
                settingsWriting.countDown()
                prefs.putString("themeMode", "dark")
            }
            acad.get(5, SECONDS)
            settings.get(5, SECONDS)
            assertEquals("dark", prefs.getString("themeMode"))
            assertEquals("2026-12-02", prefs.getString(marker))

            val rollback = IllegalStateException("injected rollback")
            val pending = snapshot(cache, "GRADES", "rolled back")
            val result = runCatching {
                db.withTransaction {
                    AcademicDataSync.apply(listOf(pending), "2026-12-03", db)
                    assertEquals("2026-12-03", prefs.getString(marker))
                    throw rollback
                }
            }
            assertSame(rollback, result.exceptionOrNull())
            assertEquals("new", cache.get("fixture", "GRADES")?.body)
            assertEquals("2026-12-02", prefs.getString(marker))
            db.readableDatabase.rawQuery("SELECT value FROM app_prefs WHERE key = ?", arrayOf(marker)).use {
                assertTrue(it.moveToFirst())
                assertEquals("2026-12-02", it.getString(0))
            }
        } finally { pool.shutdownNow() }
    }
}
