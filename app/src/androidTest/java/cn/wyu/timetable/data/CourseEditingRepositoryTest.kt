package cn.wyu.timetable.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.wyu.timetable.sync.CourseKeys
import cn.wyu.timetable.sync.SyncMerger
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class CourseEditingRepositoryTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val file = "course-edit-${UUID.randomUUID()}"
    private lateinit var db: TimetableDb
    private lateinit var swaps: DaySwapStore
    private lateinit var repo: TimetableRepository
    private val monday = LocalDate.of(2026, 9, 7)

    @Before fun setUp() {
        db = TimetableDb(context, "$file.db")
        swaps = DaySwapStore(context, file)
        repo = TimetableRepository(db, swaps)
        repo.saveWeekDates("202601", 1, (1..7).map { it to monday.plusDays((it - 1).toLong()).toString() })
    }

    @After fun tearDown() {
        db.close(); context.deleteDatabase("$file.db"); context.deleteSharedPreferences(file)
    }

    @Test fun sharedMetadataPropagatesAcrossWeeksButDatePeriodsAndAssessmentOnlyMoveTheSelectedLesson() {
        val a = insert(row(1))
        val b = insert(row(2).copy(location = "另一教室"))
        val otherClass = insert(row(3, variant = "other"))
        val otherSemester = insert(row(1, semester = "202501"))
        val deleted = insert(row(4).copy(userState = StoredCourse.STATE_DELETED))
        val incoming = repo.apiRows("202601")
        repo.editCourse(a.id, values(a).copy(name = "新名称", teacher = "新教师", location = "新地点",
            date = monday.plusDays(16), start = 3, end = 4, assessment = "考查"), 1)
        val moved = repo.find(a.id)!!
        assertEquals(3, moved.week); assertEquals(3, moved.dayOfWeek)
        assertEquals(monday.plusDays(16).toString(), moved.date)
        assertEquals(setOf(3, 4), moved.periods)
        assertEquals("10:10", moved.startTime); assertEquals("11:45", moved.endTime)
        assertEquals("考查", moved.assessmentMethod)
        listOf(a, b).forEach { original ->
            val updated = repo.find(original.id)!!
            assertEquals("新名称", updated.name); assertEquals("新教师", updated.teacher)
            assertEquals("新地点", updated.location); assertEquals(StoredCourse.STATE_EDITED, updated.userState)
            assertEquals(original.identityKey, updated.identityKey)
            assertEquals(original.raw, updated.raw); assertEquals(original.courseType, updated.courseType)
            assertEquals(original.courseSequence, updated.courseSequence)
            assertEquals(original.isRetake, updated.isRetake)
            assertEquals(original.isAttendanceExempt, updated.isAttendanceExempt)
        }
        val sibling = repo.find(b.id)!!
        assertEquals(b.date, sibling.date); assertEquals(b.periods, sibling.periods)
        assertEquals(b.assessmentMethod, sibling.assessmentMethod)
        listOf(otherClass, otherSemester, deleted).forEach { assertEquals(it, repo.find(it.id)) }
        val plan = SyncMerger.merge(repo.apiRows("202601"), incoming)
        assertTrue(plan.insert.isEmpty()); assertTrue(plan.update.isEmpty()); assertTrue(plan.deleteIds.isEmpty())
        // A second edit still finds the original teaching class after its name and date changed.
        repo.editCourse(a.id, values(moved).copy(teacher = "再次修改"), 3)
        assertEquals("再次修改", repo.find(b.id)!!.teacher)
    }

    @Test fun changingOnlyArrangementPreservesDifferentSiblingLocationsAndRejectsInvalidDatesAtomically() {
        val a = insert(row(1))
        val b = insert(row(2).copy(location = "实验室", periods = setOf(1, 3), periodEnd = 3))
        repo.editCourse(a.id, values(a).copy(date = monday.plusDays(1)), 1)
        assertEquals(b, repo.find(b.id))
        val before = repo.allRows("202601")
        assertTrue(runCatching { repo.editCourse(a.id, values(a).copy(name = "不应写入",
            date = monday.minusDays(1)), 1) }.isFailure)
        assertEquals(before, repo.allRows("202601"))
        assertTrue(runCatching { repo.editCourse(a.id, values(a).copy(start = 5, end = 4), 1) }.isFailure)
        assertEquals(before, repo.allRows("202601"))
    }

    @Test fun editedAndNewCoursesRespectDisplayedDatesWhenWholeDaysAreSwapped() {
        val a = insert(row(1))
        val displayed = monday.plusDays(9)
        swaps.save(requireNotNull(DaySwapPlan().add(monday.toString(), displayed.toString())))
        repo.editCourse(a.id, values(a).copy(date = displayed), 2)
        assertEquals(monday.toString(), repo.find(a.id)!!.date)
        assertEquals(displayed.toString(), repo.displayedDatedCourses().single().date)
        val added = repo.addCourse("202601", values(a).copy(name = "自建课", date = displayed, start = 7, end = 8), 2)
        assertEquals(StoredCourse.ORIGIN_MANUAL, added.origin)
        assertEquals(1, added.week); assertEquals(monday.toString(), added.date)
        assertEquals("16:25", added.startTime); assertEquals("18:00", added.endTime)
        assertEquals(displayed.toString(), repo.displayedDatedCourses().single { it.id == added.id }.date)
    }

    @Test fun legacyAndManualCoursesStayGroupedAfterRenamingAndDeletionOnlyRemovesOneLesson() {
        val a = insert(row(1).copy(raw = "", identityKey = "202601|1|2026-09-07|1|1|课程"))
        val b = insert(row(2).copy(raw = "", identityKey = "202601|2|2026-09-14|1|1|课程"))
        repo.editCourse(a.id, values(a).copy(name = "改名"), 1)
        repo.editCourse(a.id, values(repo.find(a.id)!!).copy(teacher = "新教师"), 1)
        assertEquals("新教师", repo.find(b.id)!!.teacher)
        repo.deleteCourse(a.id)
        assertEquals(StoredCourse.STATE_DELETED, repo.find(a.id)!!.userState)
        assertEquals(StoredCourse.STATE_EDITED, repo.find(b.id)!!.userState)
        val manual = repo.addCourse("202601", values(a).copy(name = "手动", date = monday), 1)
        val sibling = repo.addCourse("202601", values(a).copy(name = "手动", date = monday.plusDays(7)), 2)
        repo.editCourse(manual.id, values(manual).copy(name = "手动改名"), 1)
        assertEquals("手动改名", repo.find(sibling.id)!!.name)
        repo.deleteCourse(manual.id)
        assertNull(repo.find(manual.id)); assertNotNull(repo.find(sibling.id))
    }

    private fun row(week: Int, semester: String = "202601", variant: String = "class") : StoredCourse {
        val raw = JSONObject().put("kcrwdm", "task").put("jxbdm", variant).put("kcmc", "课程").toString()
        return StoredCourse(semester = semester, week = week, dayOfWeek = 1, periodStart = 1,
            periodEnd = 2, periods = setOf(1, 2), name = "课程", teacher = "教师", location = "教室",
            date = monday.plusWeeks((week - 1).toLong()).toString(), startTime = "08:15", endTime = "09:50",
            raw = raw, identityKey = CourseKeys.sourceIdentity(semester, week, 1, 1, "课程", raw),
            courseType = "必修", courseSequence = "001", isRetake = true, isAttendanceExempt = true,
            assessmentMethod = "考试")
    }
    private fun insert(row: StoredCourse): StoredCourse = repo.find(repo.insert(row))!!
    private fun values(row: StoredCourse) = CourseEditValues(row.name, row.teacher, row.location,
        LocalDate.parse(row.date), row.periodStart, row.periodEnd, row.assessmentMethod)
}
