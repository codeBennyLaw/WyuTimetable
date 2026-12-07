package cn.wyu.timetable.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class AcademicOwnerIsolationTest {
    @Test fun accountSwitchScopesWeekAgendaAndReminderSourcesWhileRetainingLocalRecords() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "academic-owner-${UUID.randomUUID()}"
        val semester = "202601"
        val date = "2026-11-09"
        val target = "2026-11-16"
        try {
            TimetableDb(context, "$name.db").use { db ->
                val account = AccountRepository(db)
                val swaps = DaySwapStore(context, name)
                val courses = TimetableRepository(db, swaps)
                val exams = ExamRepository(db)
                val tasks = ManualAgendaRepository(db)
                val weeks = TimetableWeekReader(courses, exams, tasks)
                val agenda = AgendaEventReader(courses, exams, tasks)
                val course = StoredCourse(semester = semester, week = 1, dayOfWeek = 1, periodStart = 1,
                    periodEnd = 2, periods = setOf(1, 2), name = "A课", location = "A教室", date = date,
                    startTime = "08:15", endTime = "09:50", identityKey = "shared-portal-id")
                val exam = Exam("shared-exam-id", semester, "A考试", "期末", date, "10:10", "11:45", "A考场", "A座位")
                courses.insertUnownedLegacy(course.copy(name = "归属不明的旧课程"))
                courses.insert(course.copy(name = "手动课", periodStart = 3, periodEnd = 4, periods = setOf(3, 4),
                    startTime = "10:10", endTime = "11:45", origin = StoredCourse.ORIGIN_MANUAL))
                tasks.save(ManualAgenda(title = "本地日程", date = date, startTime = "12:00", endTime = "13:00"))
                swaps.save(checkNotNull(DaySwapPlan().add(date, target)))

                account.save("A", "A", null, null)
                courses.saveWeekDates(semester, 1, listOf(1 to date))
                val aId = courses.insert(course)
                exams.replace(semester, listOf(exam))
                assertTrue(weeks.load(semester, 2).current.any { it.name == "A课" })
                assertTrue(agenda.read().any { it.title == "A考试" && it.seat == "A座位" })

                account.clearSession()
                account.save("B", "B", null, null)
                assertNull(courses.find(aId))
                assertTrue(exams.all().isEmpty())
                assertTrue(weeks.load(semester, 2).current.none { it.name == "A课" })
                assertTrue(courses.displayedWeekCoursesWithSwaps(semester, 2).none { it.name == "A课" })
                assertEquals(listOf("手动课"), courses.displayedDatedCourses().map { it.name })
                assertTrue(agenda.read().none { it.title == "A考试" || it.location == "A考场" || it.seat == "A座位" })
                assertTrue(agenda.read().any { it.title == "本地日程" })
                assertEquals(target, swaps.load().partner(date))
                courses.insert(course.copy(name = "B课"))
                exams.replace(semester, listOf(exam.copy(name = "B考试", location = "B考场", seat = "B座位")))
                assertEquals("B考试", exams.all().single().name)
                account.save("A", "A", null, null)
                assertEquals(aId, courses.apiRows(semester).single().id)
                assertEquals("A考试", exams.all().single().name)
                db.readableDatabase.rawQuery("SELECT COUNT(*) FROM courses WHERE owner IS NULL", null).use {
                    assertTrue(it.moveToFirst()); assertEquals(2, it.getInt(0))
                }
            }
        } finally { context.deleteDatabase("$name.db"); context.deleteSharedPreferences(name) }
    }
}
