package cn.wyu.timetable.data

import android.content.ContentValues
import android.os.Bundle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** 独立数据库和模拟学期，验证批量写入、回滚、账号隔离及持续读写。 */
@RunWith(AndroidJUnit4::class)
class WeekDateBatchTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun batchOnlyReplacesChangedWeeksAndPublishesAfterCommit() = withDb { db, repo ->
        val account = AccountRepository(db)
        val weeks = calendar(3)
        account.save("fixture-a", "A", null, null)
        repo.saveWeekDates("202601", weeks)
        val revision = db.courseRevision.get()
        repo.saveWeekDates("202601", weeks)
        assertEquals(revision, db.courseRevision.get())
        val changed = listOf(1 to "2026-10-05")
        repo.saveWeekDates("202601", mapOf(2 to changed))
        assertEquals(weeks.getValue(1).toMap(), repo.weekDates("202601", 1))
        assertEquals(changed.toMap(), repo.weekDates("202601", 2))
        val committed = db.courseRevision.get()
        assertTrue(runCatching {
            db.withTransaction {
                repo.saveWeekDates("202601", weeks)
                assertEquals(weeks.getValue(2).toMap(), repo.weekDates("202601", 2))
                error("fixture rollback")
            }
        }.isFailure)
        assertEquals(committed, db.courseRevision.get())
        assertEquals(changed.toMap(), repo.weekDates("202601", 2))
        account.save("fixture-b", "B", null, null)
        assertTrue(repo.weekDates("202601", 1).isEmpty())
        repo.saveWeekDates("202601", weeks)
        account.save("fixture-a", "A", null, null)
        assertEquals(changed.toMap(), repo.weekDates("202601", 2))
    }

    @Test fun concurrentReadersSeeCompleteCalendarCommits() = withDb { db, repo ->
        AccountRepository(db).save("fixture", "样例", null, null)
        val first = calendar(35)
        val next = calendar(35, 7)
        repo.saveWeekDates("202601", first)
        val workers = Executors.newFixedThreadPool(5)
        try {
            val writer = workers.submit { repeat(30) { repo.saveWeekDates("202601", if (it % 2 == 0) next else first) } }
            val readers = (1..4).map {
                workers.submit { repeat(100) {
                    val dates = repo.weekDates("202601", 1)
                    assertTrue(dates == first.getValue(1).toMap() || dates == next.getValue(1).toMap())
                } }
            }
            writer.get(30, TimeUnit.SECONDS)
            readers.forEach { it.get(30, TimeUnit.SECONDS) }
        } finally { workers.shutdownNow() }
    }

    @Test fun compareCalendarWritesAtIncreasingDatabaseSizes() = withDb { db, repo ->
        AccountRepository(db).save("fixture", "样例", null, null)
        val weeks = calendar(35)
        val sqlite = db.writableDatabase
        // 逐周 SQL 与 5.3.1 相同；均在单个外层事务中测量，不把建库和造数算入耗时。
        fun oldSave() = db.withTransaction { w ->
            weeks.forEach { (week, dates) ->
                if (repo.weekDates("202601", week) == dates.toMap()) return@forEach
                w.delete("week_dates", "owner = ? AND semester = ? AND week = ?", arrayOf("fixture", "202601", "$week"))
                dates.forEach { (day, date) ->
                    w.insertOrThrow("week_dates", null, ContentValues().apply {
                        put("owner", "fixture"); put("semester", "202601"); put("week", week)
                        put("day", day); put("date", date)
                    })
                }
            }
        }
        fun time(block: () -> Unit): Double {
            val start = System.nanoTime(); block(); return (System.nanoTime() - start) / 1e6
        }
        for (rows in listOf(1_000, 10_000, 100_000)) {
            sqlite.delete("week_dates", null, null)
            db.withTransaction { w ->
                w.compileStatement("INSERT INTO week_dates(owner,semester,week,day,date) VALUES('history',?,1,1,'2020-01-01')").use { insert ->
                    repeat(rows) { insert.bindString(1, "history-$it"); insert.executeInsert() }
                }
            }
            val results = linkedMapOf<String, List<Double>>()
            for (bulk in listOf(false, true)) {
                val save = { if (bulk) repo.saveWeekDates("202601", weeks) else oldSave() }
                results[if (bulk) "batch" else "weekly"] = (0 until 12).map {
                    sqlite.delete("week_dates", "owner = ?", arrayOf("fixture"))
                    time(save)
                }.drop(2)
                results[if (bulk) "batchUnchanged" else "weeklyUnchanged"] = (0 until 12).map { time(save) }.drop(2)
            }
            val plan = sqlite.rawQuery("EXPLAIN QUERY PLAN SELECT week,day,date FROM week_dates WHERE owner = ? AND semester = ? AND week IN (1,2,3)",
                arrayOf("fixture", "202601")).use { c -> buildList { while (c.moveToNext()) add(c.getString(3)) }.joinToString() }
            assertTrue(plan.contains("INDEX"))
            instrumentation.sendStatus(2, Bundle().apply {
                putInt("calendarHistoryRows", rows)
                putString("queryPlan", plan)
                results.forEach { (name, times) ->
                    val sorted = times.sorted()
                    putString(name, "meanMs=${times.average()},p50Ms=${sorted[4]},p90Ms=${sorted[8]},maxMs=${sorted.last()}")
                }
            })
        }
    }

    private fun calendar(weeks: Int, offset: Long = 0): Map<Int, List<Pair<Int, String>>> {
        val anchor = LocalDate.parse("2026-09-07").plusDays(offset)
        return (1..weeks).associateWith { week -> (1..7).map { day -> day to anchor.plusDays(((week - 1) * 7 + day - 1).toLong()).toString() } }
    }

    private fun withDb(test: (TimetableDb, TimetableRepository) -> Unit) {
        val context = instrumentation.targetContext
        val name = "calendar-${UUID.randomUUID()}.db"
        val swaps = DaySwapStore(context, name)
        try { TimetableDb(context, name).use { test(it, TimetableRepository(it, swaps)) } }
        finally { context.deleteDatabase(name); context.deleteSharedPreferences(name) }
    }
}
