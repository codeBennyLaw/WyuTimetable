package cn.wyu.timetable.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.SECONDS

@RunWith(AndroidJUnit4::class)
class TimetableTransactionTest {
    @Test fun walReadersSeeCommittedRowsWhileWriterIsPausedAndRollbackKeepsRevisions() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "wal-fixture-${UUID.randomUUID()}.db"
        val workers = Executors.newFixedThreadPool(2)
        val release = CountDownLatch(1)
        val writing = CountDownLatch(1)
        val db = TimetableDb(context, name)
        try {
            val prefs = PrefsRepository(db)
            prefs.putString("fixture", "committed")
            val initial = db.courseRevision.get()
            val write = workers.submit {
                try {
                    db.withTransaction {
                        prefs.putString("fixture", "uncommitted")
                        db.coursesChanged(); db.eventsChanged()
                        writing.countDown()
                        check(release.await(5, SECONDS))
                        error("fixture rollback")
                    }
                } catch (failure: IllegalStateException) {
                    assertEquals("fixture rollback", failure.message)
                }
            }
            assertTrue(writing.await(5, SECONDS))
            val read = workers.submit<String> {
                db.readableDatabase.rawQuery("SELECT value FROM app_prefs WHERE key='fixture'", null).use {
                    check(it.moveToFirst()); it.getString(0)
                }
            }
            assertEquals("committed", read.get(2, SECONDS))
            release.countDown(); write.get(5, SECONDS)
            assertEquals(initial, db.courseRevision.get())
            assertEquals(0, db.eventRevision.get())
            assertEquals("committed", prefs.getString("fixture"))
            db.withTransaction {
                db.withTransaction { db.coursesChanged(); db.eventsChanged() }
                prefs.putString("fixture", "next")
            }
            assertEquals(initial + 1, db.courseRevision.get())
            assertEquals(1, db.eventRevision.get())
            assertEquals("next", prefs.getString("fixture"))
        } finally {
            release.countDown(); workers.shutdownNow(); workers.awaitTermination(5, SECONDS)
            db.close(); context.deleteDatabase(name)
        }
    }
}
