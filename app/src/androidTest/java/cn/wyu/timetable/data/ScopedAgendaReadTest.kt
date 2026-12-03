package cn.wyu.timetable.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ScopedAgendaReadTest {
    @Test fun windowMatchesFullReadIncludingCourseSwappedInAndUndatedManualCourse() = withDb { db, swaps ->
        val courses = TimetableRepository(db, swaps)
        val exams = ExamRepository(db)
        val tasks = ManualAgendaRepository(db)
        val reader = AgendaEventReader(courses, exams, tasks)
        AccountRepository(db).save("fixture-A", "测试账号", null, null)
        courses.saveWeekDates(semester, 1, listOf(1 to "2026-09-07", 2 to "2026-09-08"))
        val outside = StoredCourse(semester = semester, week = 3, dayOfWeek = 1, periodStart = 3, periodEnd = 4, periods = setOf(3, 4),
            date = "2026-09-21", name = "跨周调入", startTime = "10:10", endTime = "11:45")
        courses.insert(outside.copy(identityKey = "fixture-source"))
        courses.insert(outside.copy(week = 1, dayOfWeek = 2, date = "", name = "旧版手动课",
            origin = StoredCourse.ORIGIN_MANUAL, startTime = "", endTime = ""))
        courses.insert(outside.copy(week = 1, date = "2026-09-07", name = "跨周调出", identityKey = "fixture-out"))
        swaps.save(checkNotNull(DaySwapPlan().add("2026-09-07", outside.date)))
        exams.replace(semester, listOf(exam("2026-09-08")))
        val task = tasks.save(ManualAgenda(title = "自建日程", date = "2026-09-09", startTime = "09:00", endTime = "10:00"))

        val first = "2026-09-07"
        val last = "2026-09-09"
        val window = reader.readBetween(first, last)
        assertEquals(reader.read().filter { it.date in first..last }.groupBy { it.date }, window)
        assertEquals(listOf("跨周调入"), window.getValue(first).map { it.title })
        assertTrue(window.getValue("2026-09-08").any { it.title == "旧版手动课" })
        val snapshots = BackgroundEvents(db, courses, exams, tasks, swaps)
        val previous = snapshots.read()
        assertSame(previous, snapshots.read())
        tasks.delete(task)
        val afterEdit = snapshots.read()
        assertNotSame(previous, afterEdit)
        assertFalse(afterEdit.tasks.any { it.id == task })
        val refreshed = reader.refreshDates(window, setOf(first, last))
        assertFalse(refreshed.containsKey(last))
        assertSame(window.getValue("2026-09-08"), refreshed.getValue("2026-09-08"))
        assertEquals(window.getValue(first), refreshed.getValue(first))

        AccountRepository(db).save("fixture-B", "另一账号", null, null)
        val switched = snapshots.read()
        assertEquals("fixture-B", switched.owner)
        assertTrue(switched.exams.isEmpty())
        assertFalse(switched.courses.any { it.name == "跨周调入" })
    }

    @Test fun examHintsDeduplicateWeeksAndKeepUncommittedRowsOutOfCache() = withDb { db, swaps ->
        val courses = TimetableRepository(db, swaps)
        val account = AccountRepository(db)
        account.save("fixture-A", "测试账号", null, null)
        courses.saveWeekDates(semester, 1, listOf(2 to "2026-09-08"))
        val source = StoredCourse(semester = semester, week = 1, dayOfWeek = 1, periodStart = 1, periodEnd = 2,
            periods = setOf(1, 2), date = "2026-09-07", name = "程序设计", startTime = "08:15", raw = """{"kcrwdm":"task"}""")
        courses.insert(source.copy(identityKey = "lesson1"))
        courses.insert(source.copy(week = 2, date = "2026-09-14", identityKey = "lesson2"))
        courses.insert(source.copy(name = "已删除", identityKey = "deleted", userState = StoredCourse.STATE_DELETED))
        courses.insert(source.copy(name = "旧版手动课", dayOfWeek = 2, date = "", startTime = "",
            raw = "", origin = StoredCourse.ORIGIN_MANUAL))
        val hints = ExamCourseHints(db, courses)
        val baseline = hints.read()
        assertEquals(setOf("程序设计", "旧版手动课"), baseline.names[semester])
        assertEquals(1, baseline.hints.count { it.taskId == "task" })
        assertEquals(setOf("程序设计"), courses.datedCourseNames()[semester])
        assertSame(baseline, hints.read())
        val failure = runCatching {
            db.withTransaction {
                courses.insert(source.copy(name = "回滚课程", identityKey = "temporary"))
                assertTrue(hints.read().hints.any { it.name == "回滚课程" })
                error("回滚测试")
            }
        }.exceptionOrNull()
        assertEquals("回滚测试", failure?.message)
        assertEquals(baseline, hints.read())
        account.save("fixture-B", "另一账号", null, null)
        assertEquals(listOf("旧版手动课"), hints.read().hints.map { it.name })
    }

    private fun withDb(run: (TimetableDb, DaySwapStore) -> Unit) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "agenda-scope-${UUID.randomUUID()}"
        try { TimetableDb(context, "$name.db").use { run(it, DaySwapStore(context, name)) } }
        finally { context.deleteDatabase("$name.db"); context.deleteSharedPreferences(name) }
    }

    private fun exam(date: String) = Exam("fixture", semester, "样例考试", "期末考试", date, "08:15", "09:50")
    private val semester = "202601"
}
