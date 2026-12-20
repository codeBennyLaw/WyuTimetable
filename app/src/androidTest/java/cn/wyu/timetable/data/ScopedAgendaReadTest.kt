package cn.wyu.timetable.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.ZoneId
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
        val firstDate = LocalDate.parse(first)
        val previous = snapshots.read(firstDate)
        assertSame(previous, snapshots.read(firstDate))
        assertTrue(previous.tasks.any { it.id == task })
        tasks.delete(task)
        val afterEdit = snapshots.read(firstDate)
        assertNotSame(previous, afterEdit)
        assertFalse(afterEdit.tasks.any { it.id == task })
        val refreshed = reader.refreshDates(window, setOf(first, last))
        assertFalse(refreshed.containsKey(last))
        assertSame(window.getValue("2026-09-08"), refreshed.getValue("2026-09-08"))
        assertEquals(window.getValue(first), refreshed.getValue(first))

        AccountRepository(db).save("fixture-B", "另一账号", null, null)
        val switched = snapshots.read(firstDate)
        assertEquals("fixture-B", switched.owner)
        assertTrue(switched.exams.isEmpty())
        assertFalse(switched.courses.any { it.name == "跨周调入" })
    }

    @Test fun windowAndSingleDateRefreshKeepCrossSemesterDeferredClassification() = withDb { db, swaps ->
        val courses = TimetableRepository(db, swaps)
        val exams = ExamRepository(db)
        val reader = AgendaEventReader(courses, exams, ManualAgendaRepository(db))
        AccountRepository(db).save("fixture", "样例", null, null)
        exams.replace(semester, listOf(exam("2026-09-08")))
        exams.replace("202602", listOf(exam("2027-03-08").copy(id = "deferred", semester = "202602", kind = "缓考")))
        val expected = reader.read().filter { it.date == "2026-09-08" }
        assertEquals("已缓考", expected.single().examTag)
        assertEquals(expected, reader.readBetween("2026-09-08", "2026-09-08")["2026-09-08"])
        assertEquals(expected, reader.refreshDates(emptyMap(), setOf("2026-09-08"))["2026-09-08"])
    }

    @Test fun futureSnapshotSkipsHistoryAndKeepsSwapsAndFarAwayExams() = withDb { db, swaps ->
        val courses = TimetableRepository(db, swaps)
        val exams = ExamRepository(db)
        val tasks = ManualAgendaRepository(db)
        AccountRepository(db).save("fixture-A", "测试账号", null, null)
        val today = LocalDate.parse("2026-09-07")
        val later = today.plusMonths(4)
        val old = StoredCourse(semester = "202401", week = 1, dayOfWeek = 1, periodStart = 1, periodEnd = 2,
            periods = setOf(1, 2), date = "2024-09-09", name = "历史课程", startTime = "08:15", endTime = "09:50")
        val pastMonday = LocalDate.parse(old.date)
        courses.insertAll((0 until 800).map { index ->
            val week = index % 20
            val day = index / 20 % 7
            old.copy(week = week + 1, dayOfWeek = day + 1,
                date = pastMonday.plusWeeks(week.toLong()).plusDays(day.toLong()).toString(),
                identityKey = "history-$index", name = "历史课$index")
        })
        val swapped = old.copy(semester = "202503", date = "2026-08-31", name = "跨周调入", identityKey = "swap")
        val current = old.copy(semester = semester, date = today.toString(), name = "今日日程课程", identityKey = "today")
        courses.insertAll(listOf(swapped, current))
        val movedTo = today.plusDays(1)
        val plan = checkNotNull(DaySwapPlan().add(swapped.date, movedTo.toString()))
        swaps.save(plan)
        exams.replace("202401", (1..120).map { exam("2024-12-01").copy(semester = "202401", id = "exam-$it",
            kind = "缓考") })
        val futureExam = exam(later.toString()).copy(id = "future")
        exams.replace(semester, listOf(futureExam))
        tasks.save(ManualAgenda(title = "历史日程", date = "2024-09-09", startTime = "09:00", endTime = "10:00"))
        val sources = courses.readDatedCourseInputs()
        val scoped = courses.readDatedCourseInputs(today, plan)
        assertEquals(802, sources.rows.size)
        assertEquals(2, scoped.rows.size)
        assertEquals(121, exams.all().size)
        assertEquals(1, exams.fromDate(today.toString()).size)
        assertEquals(listOf(futureExam), exams.onDates(setOf(today.toString(), later.toString())))

        val store = BackgroundEvents(db, courses, exams, tasks, swaps)
        val snapshot = store.read(today)
        val expected = courses.displayedDatedCourses().filter { it.date >= today.toString() }
        assertEquals(expected, snapshot.courses)
        assertEquals(listOf(today.toString(), movedTo.toString()), snapshot.courses.map { it.date })
        assertEquals(listOf(futureExam), snapshot.exams)
        assertTrue(snapshot.tasks.isEmpty())
        assertEquals(3, snapshot.timeline.size)
        val noon = today.atTime(12, 0).atZone(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli()
        assertEquals("距离下一次上课", AgendaCountdown.select(snapshot.timeline, noon)?.label)
        val nextDay = store.read(movedTo)
        assertEquals(listOf("跨周调入"), nextDay.courses.map { it.name })
        assertEquals(listOf(futureExam), nextDay.exams)
        val tags = ExamClassification.tagsForIds(exams.classificationRows(), setOf(futureExam.id)) { emptySet() }
        assertEquals("缓考", tags[futureExam.id])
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
