package cn.wyu.timetable.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.net.TimetableParser
import cn.wyu.timetable.net.WeekMath
import cn.wyu.timetable.net.parseBulk
import cn.wyu.timetable.sync.PortalCourseExpansion
import cn.wyu.timetable.sync.SyncMerger
import cn.wyu.timetable.widget.WidgetData
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class PortalSundayRepositoryTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val file = "portal-sunday-${UUID.randomUUID()}"
    private lateinit var db: TimetableDb
    private lateinit var repo: TimetableRepository
    private val monday = LocalDate.of(2026, 8, 31)

    @Before fun setUp() {
        db = TimetableDb(context, "$file.db")
        repo = TimetableRepository(db, DaySwapStore(context, file))
        (1..20).forEach { week -> repo.saveWeekDates("202601", week,
            (1..7).map { day -> day to monday.plusWeeks((week - 1).toLong()).plusDays((day - 1).toLong()).toString() }) }
    }

    @After fun tearDown() {
        db.close(); context.deleteDatabase("$file.db"); context.deleteSharedPreferences(file)
    }

    private fun incoming(weeks: String = "8"): List<StoredCourse> {
        val calendar = requireNotNull(WeekMath.portalCalendar((1..7).map { day ->
            day to monday.plusDays((if (day == 7) -1 else day - 1).toLong()).toString()
        }))
        val body = JSONArray()
        listOf(1 to 4, 9 to 10).forEach { (start, end) -> body.put(JSONObject().apply {
            put("kcmc", "数据库课程设计"); put("xq", 7); put("zc", weeks)
            put("ps", start); put("pe", end); put("kcrwdm", "database"); put("jxbdm", "class-a")
            put("qssj", if (start == 1) "08:15" else "19:30")
            put("jssj", if (start == 1) "11:45" else "21:05")
        }) }
        return PortalCourseExpansion.expand("202601", TimetableParser.parseBulk(body), calendar)
    }

    private fun refresh(rows: List<StoredCourse>) = db.withTransaction {
        val plan = SyncMerger.merge(repo.apiRows("202601"), rows)
        plan.deleteIds.forEach(repo::deleteById)
        plan.insert.forEach(repo::insert)
        plan.update.forEach(repo::update)
    }

    @Test fun oldSundayRowsAreUpdatedInPlaceAndAllConsumersReadOctober18() {
        val incoming = incoming()
        val ids = incoming.map { repo.insert(it.copy(week = 8, date = "2026-10-25")) }.toSet()
        refresh(incoming)
        assertEquals(ids, repo.apiRows("202601").map { it.id }.toSet())
        assertEquals(2, repo.weekCourses("202601", 7).size)
        assertTrue(repo.weekCourses("202601", 8).isEmpty())
        assertEquals("2026-10-18", repo.weekDates("202601", 7)[7])
        assertEquals("2026-10-25", repo.weekDates("202601", 8)[7])
        assertEquals(listOf("2026-10-18", "2026-10-18"), repo.displayedWeekCourses("202601", 7).map { it.date })
        assertTrue(repo.displayedWeekCourses("202601", 8).isEmpty())
        val events = repo.displayedDatedCourses().mapNotNull(AgendaEvent::from)
        assertEquals(listOf("2026-10-18", "2026-10-18"), events.map { it.date })
        assertEquals(listOf("2026-10-18", "2026-10-18"), repo.datedCoursesFrom(LocalDate.of(2026, 10, 18)).map { it.date })
        assertTrue(repo.datedCoursesFrom(LocalDate.of(2026, 10, 19)).isEmpty())
        val widget = WidgetData.groupByDay(repo.displayedWeekCoursesWithSwaps("202601", 7))
        assertEquals("周日", (widget.first() as WidgetData.Item.Header).label)
        assertEquals(listOf("2026-10-18", "2026-10-18"), widget.filterIsInstance<WidgetData.Item.CourseRow>().map { it.date })
        refresh(incoming)
        assertEquals(ids, repo.apiRows("202601").map { it.id }.toSet())
    }

    @Test fun firstSundayAppearsInCurrentAndAdjacentWeekSnapshots() {
        refresh(incoming("1,2"))
        val reader = TimetableWeekReader(repo, ExamRepository(db), ManualAgendaRepository(db))
        val sunday = monday.minusDays(1)
        val snapshot = reader.load("202601", null, today = sunday)
        assertEquals(0, snapshot.week)
        assertEquals(2, snapshot.current.size)
        assertEquals(sunday.toString(), snapshot.currentDates[7])
        assertEquals(2, snapshot.next.size)
        val following = reader.load("202601", 1, today = monday)
        assertEquals(2, following.previous.size)
        assertEquals(snapshot.currentDates, following.previousDates)
    }

    @Test fun firstSundayDoesNotRepeatAndManualOrEditedArrangementsArePreserved() {
        refresh(incoming("1,2"))
        assertEquals(2, repo.weekCourses("202601", 1).size)
        assertTrue(repo.weekCourses("202601", 2).isEmpty())
        assertEquals(4, repo.displayedDatedCourses().size)
        assertEquals(2, repo.displayedDatedCourses().count { it.date == "2026-08-30" })
        val original = repo.apiRows("202601").first { it.week == 1 }
        repo.update(original.copy(userState = StoredCourse.STATE_EDITED, date = "2026-09-20", week = 3))
        val deleted = repo.apiRows("202601").first { it.week == 0 }
        repo.deleteCourse(deleted.id)
        val manual = original.copy(id = 0, origin = StoredCourse.ORIGIN_MANUAL, name = "自建课程",
            week = 8, date = "2026-10-25", identityKey = "")
        val manualId = repo.insert(manual)
        refresh(incoming("1,2"))
        assertEquals("2026-09-20", repo.find(original.id)!!.date)
        assertEquals(StoredCourse.STATE_DELETED, repo.find(deleted.id)!!.userState)
        assertEquals("2026-10-25", repo.find(manualId)!!.date)
        assertEquals(4, repo.apiRows("202601").size)
    }
}
