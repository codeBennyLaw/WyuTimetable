package cn.wyu.timetable.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.net.PortalWeekCalendar
import cn.wyu.timetable.net.TimetableParser
import cn.wyu.timetable.net.parseBulk
import cn.wyu.timetable.sync.PortalCourseExpansion
import cn.wyu.timetable.sync.SemesterLessonResolver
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

/** 独立真实 SQLite 与调换存储，检查刷新后两侧日期、日程和组件的读取结果。 */
@RunWith(AndroidJUnit4::class)
class LessonRefreshSwapRepositoryTest {
    private val context=InstrumentationRegistry.getInstrumentation().targetContext
    private val file="lesson-refresh-${UUID.randomUUID()}"
    private lateinit var db:TimetableDb
    private lateinit var swaps:DaySwapStore
    private lateinit var repo:TimetableRepository
    private val source="2026-11-13"
    private val target="2026-11-16"
    private val monday=LocalDate.of(2026,8,31)
    @Before fun setup() {
        db=TimetableDb(context,"$file.db");swaps=DaySwapStore(context,file);repo=TimetableRepository(db,swaps)
        (1..20).forEach { week->repo.saveWeekDates("202601",week,(1..7).map {day->day to monday.plusWeeks((week-1).toLong()).plusDays((day-1).toLong()).toString()}) }
        swaps.save(DaySwapPlan().add(source,target)!!)
    }
    @After fun cleanup(){db.close();context.deleteDatabase("$file.db");context.deleteSharedPreferences(file)}
    private fun incoming():List<StoredCourse> {
        val row=JSONObject().apply {
            put("xnxqdm","202601");put("kcrwdm","android-task");put("jxbdm","class-a")
            put("kcmc","Android开发技术");put("xq",5);put("zc","11");put("ps",3);put("pe",4)
            put("qssj","10:10");put("jssj","11:45")
            put("zc","11,1,2");put("kxh","3,6,9")
            put("teaxms","司徒伟俊,余国雄");put("jxcdmc","北主楼401,北主楼604")
        }
        val resolved=SemesterLessonResolver.resolve(TimetableParser.parseBulk(JSONArray().put(row),"202601")) { week ->
            val actual=JSONObject(row.toString()).put("zc",week.toString()).put("kxh",if(week==11)"9" else "3")
                .put("teaxms","余国雄").put("jxcdmc","北主楼401")
            TimetableParser.parseBulk(JSONArray().put(actual),"202601")
        }
        val android=PortalCourseExpansion.expand("202601",resolved,PortalWeekCalendar(monday,false)).single{it.week==11}
        val other=android.copy(week=12,dayOfWeek=1,date=target,periodStart=5,periodEnd=6,periods=setOf(5,6),name="另一门课",
            startTime="14:30",endTime="16:05",teacher="另一位教师",location="北主楼204",identityKey="v2:other",raw="")
        return listOf(android,other)
    }
    private fun refresh(rows:List<StoredCourse>,replace:Boolean=false)=db.withTransaction {
        if(replace)repo.deleteSemesterCourses("202601")
        val plan=SyncMerger.merge(repo.apiRows("202601"),rows)
        plan.deleteIds.forEach(repo::deleteById);plan.update.forEach(repo::update);plan.insert.forEach(repo::insert)
    }
    private fun assertProjections() {
        val raw=repo.apiRows("202601").single{it.name=="Android开发技术"}
        assertEquals("余国雄",raw.teacher);assertEquals("北主楼401",raw.location)
        assertEquals(source,raw.date);assertEquals(11,raw.week);assertEquals(5,raw.dayOfWeek)
        val plan=swaps.load();assertEquals(target,plan.partner(source));assertEquals(source,plan.partner(target))
        val projected=repo.displayedDatedCourses().single{it.name==raw.name}
        assertEquals(target,projected.date);assertEquals(1,projected.dayOfWeek);assertTrue(projected.isSwapped)
        assertEquals("余国雄",projected.teacher);assertEquals("北主楼401",projected.location)
        val event=AgendaEvent.from(projected)!!;assertEquals(target,event.date);assertTrue(event.swapped)
        assertFalse(repo.displayedWeekCoursesWithSwaps("202601",11).any{it.name==raw.name})
        val widget=WidgetData.groupByDay(repo.displayedWeekCoursesWithSwaps("202601",12))
            .filterIsInstance<WidgetData.Item.CourseRow>().single{it.name==raw.name}
        assertEquals(target,widget.date);assertEquals("北主楼401",widget.location)
        val reverse=repo.displayedDatedCourses().single{it.name=="另一门课"}
        assertEquals(source,reverse.date);assertEquals(5,reverse.dayOfWeek);assertTrue(reverse.isSwapped)
    }
    @Test fun incrementalRefreshCorrectsSQLiteAndKeepsCrossWeekSwapsAndManualRows() {
        val fresh=incoming();val id=repo.insert(fresh[0].copy(teacher="司徒伟俊,余国雄",location="北主楼401/604"));repo.insert(fresh[1])
        val manual=repo.insert(fresh[0].copy(origin=StoredCourse.ORIGIN_MANUAL,identityKey="",name="自建课程",periodStart=7,periodEnd=8,periods=setOf(7,8)))
        refresh(fresh)
        assertEquals(id,repo.apiRows("202601").single{it.name==fresh[0].name}.id)
        assertNotNull(repo.find(manual));assertProjections()
        refresh(fresh);assertProjections()
    }
    @Test fun fullManualRefreshReplacesThePortalRowsButNeverChangesTheSwapRecords() {
        val fresh=incoming();repo.insert(fresh[0].copy(teacher="司徒伟俊,余国雄",location="北主楼401/604"));repo.insert(fresh[1])
        refresh(fresh,replace=true);assertProjections()
    }
    @Test fun weekCacheReflectsCommittedWritesWithoutLeakingRolledBackRows() {
        val row = incoming()[0]
        val id = repo.insert(row.copy(location = "旧教室"))
        val reader = TimetableWeekReader(repo, ExamRepository(db), ManualAgendaRepository(db))
        fun location() = reader.load("202601", 12).current.single().location

        assertEquals("旧教室", location())
        assertEquals("旧教室", reader.load("202601", 11).next.single().location)
        runCatching {
            db.withTransaction {
                repo.update(repo.find(id)!!.copy(location = "回滚教室"))
                assertEquals("回滚教室", location())
                error("模拟同步失败")
            }
        }.onSuccess { fail("应回滚事务") }
        assertEquals("旧教室", location())
        refresh(listOf(row))
        assertEquals(row.location, location())
        swaps.save(swaps.load().remove(source))
        assertTrue(reader.load("202601", 12).current.isEmpty())
        assertEquals(row.location, reader.load("202601", 11).current.single().location)
    }
    @Test fun removingTheSwapAfterRefreshRestoresTheOriginalDatesWithTheNewMetadata() {
        refresh(incoming());assertProjections()
        swaps.save(swaps.load().remove(source))
        val restored=repo.displayedDatedCourses().single{it.name=="Android开发技术"}
        assertEquals(source,restored.date);assertEquals(5,restored.dayOfWeek);assertFalse(restored.isSwapped)
        assertEquals("余国雄",restored.teacher);assertEquals("北主楼401",restored.location)
    }

    @Test fun editingDatePairsKeepsRejectedChangesAndOriginalCoursesOutOfStorageUpdates() {
        refresh(incoming())
        val editor = DaySwapEditor(repo, swaps)
        val first = LocalDate.parse(source)
        val second = LocalDate.parse(target)
        val occupied = second.plusDays(2)
        swaps.save(checkNotNull(swaps.load().add(first.minusDays(1).toString(), occupied.toString())))
        val originalPairs = swaps.load().pairs
        val originalCourses = repo.apiRows("202601")

        assertEquals(DaySwapEditor.Rejection.SAME_DATE, editor.swap("202601", 11, first, first))
        assertEquals(DaySwapEditor.Rejection.OUTSIDE_SEMESTER, editor.swap("202601", 11, first, first.plusYears(1)))
        assertEquals(DaySwapEditor.Rejection.ALREADY_PAIRED, editor.swap("202601", 11, first, occupied))
        assertEquals(DaySwapEditor.Rejection.NO_COURSES,
            editor.swap("202601", 12, second.plusDays(3), second.plusDays(4)))
        assertEquals(originalPairs, swaps.load().pairs)

        val replacement = second.plusWeeks(1)
        assertNull(editor.swap("202601", 11, first, replacement))
        assertEquals(replacement.toString(), editor.partner(first))
        assertNull(editor.partner(second))
        editor.cancel(replacement)
        assertEquals(originalPairs.drop(1), swaps.load().pairs)
        assertEquals(originalCourses, repo.apiRows("202601"))
    }

    @Test fun weekReadersKeepTheirUndatedFallbacksAndShareTheCrossWeekProjection() {
        val semester = "202602"
        val undated = StoredCourse(semester = semester, week = 1, dayOfWeek = 5,
            periodStart = 1, periodEnd = 2, periods = setOf(1, 2), name = "待补日期")
        val id = repo.insert(undated)
        repo.insert(undated.copy(week = 0, dayOfWeek = 2, name = "每周课程"))
        val reader = TimetableWeekReader(repo, ExamRepository(db), ManualAgendaRepository(db))

        assertTrue(reader.load(semester, 1).current.isEmpty())
        assertEquals(setOf("待补日期", "每周课程"),
            repo.displayedWeekCoursesWithSwaps(semester, 1).map { it.name }.toSet())

        repo.saveWeekDates(semester, 1, listOf(1 to "2026-11-09"))
        val page = reader.load(semester, 2).current
        val widget = repo.displayedWeekCoursesWithSwaps(semester, 2)
        assertEquals(setOf("待补日期", "每周课程"), page.map { it.name }.toSet())
        assertEquals(page.map { it.name to it.date }.toSet(), widget.map { it.name to it.date }.toSet())
        assertEquals(target, page.single { it.name == "待补日期" }.date)
        assertTrue(widget.single { it.name == "待补日期" }.isSwapped)
        assertEquals("", repo.find(id)?.date)
    }
}
