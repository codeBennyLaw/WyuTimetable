package cn.wyu.timetable

import cn.wyu.timetable.data.AgendaEvent
import cn.wyu.timetable.data.DaySwapPlan
import cn.wyu.timetable.data.StoredCourse
import cn.wyu.timetable.conflict.ProjectedCourse
import org.junit.Assert.*
import org.junit.Test

class DaySwapTest {
    @Test fun pairsAreReversibleAndDoNotOverlap() {
        val first = "2026-10-12"
        val second = "2026-10-18"
        val plan = DaySwapPlan().add(first, second)!!
        assertEquals(second, plan.partner(first))
        assertEquals(first, plan.partner(second))
        assertNull(plan.add(first, "2026-10-19"))
        assertNull(plan.add("2026-10-19", second))
        assertNull(plan.add(first, first))
        assertNull(plan.add("not-a-date", second))
        val original = StoredCourse(semester = "2026-2027-1", week = 1, dayOfWeek = 1,
            periodStart = 1, periodEnd = 2, periods = setOf(1, 2), name = "高数", date = first)
        assertEquals(7, plan.project(original).dayOfWeek)
        assertEquals(second, plan.project(original).date)
        assertTrue(plan.project(original).isSwapped)
        assertEquals(first, original.date)
        assertNull(plan.remove(second).partner(first))
    }

    @Test fun agendaPreservesIndependentCourseFlags() {
        val event = AgendaEvent.from(StoredCourse(
            semester = "2026-2027-1", week = 1, dayOfWeek = 1, periodStart = 1, periodEnd = 2,
            periods = setOf(1, 2), name = "高数", date = "2026-10-12",
            startTime = "08:15", endTime = "09:50", isSwapped = true, isRetake = true
        ))!!
        assertTrue(event.swapped)
        assertTrue(event.retake)
        assertFalse(event.exam)
        assertEquals(listOf("课程", "线上", "调课", "重修"), event.labels)
        assertEquals(listOf("考试", "缓考"),
            AgendaEvent("2026-10-12", "高数", "", 1, 2, true, deferred = true).labels)
    }

    @Test fun weekWidgetGroupsSwappedCoursesByTheirEffectiveDate() {
        val monday = "2026-10-12"
        val sunday = "2026-10-18"
        val row = StoredCourse(id = 1, semester = "202601", week = 1, dayOfWeek = 1,
            periodStart = 1, periodEnd = 2, periods = setOf(1, 2), name = "软件工程",
            date = monday, startTime = "08:15", endTime = "09:50")
        val plan = DaySwapPlan().add(monday, sunday)!!
        val projected = plan.projectWeek(listOf(ProjectedCourse(row)), 1,
            setOf(monday, sunday)) { it.date }.map { it.course }
        val items = cn.wyu.timetable.widget.WidgetData.groupByDay(projected)
        assertEquals("周日", (items.first() as cn.wyu.timetable.widget.WidgetData.Item.Header).label)
        assertEquals(sunday, (items.last() as cn.wyu.timetable.widget.WidgetData.Item.CourseRow).date)
        assertEquals(monday, row.date)
        val restored = plan.remove(monday).projectWeek(listOf(ProjectedCourse(row)), 1,
            setOf(monday, sunday)) { it.date }.map { it.course }
        assertEquals("周一", (cn.wyu.timetable.widget.WidgetData.groupByDay(restored).first()
            as cn.wyu.timetable.widget.WidgetData.Item.Header).label)
    }

    @Test fun movesCoursesAcrossWeeksAndLeavesOriginalRowsUnchanged() {
        val first = StoredCourse(id = 1, semester = "202601", week = 1, dayOfWeek = 1,
            periodStart = 1, periodEnd = 2, periods = setOf(1, 2), name = "第一周", date = "2026-10-05")
        val second = first.copy(id = 2, week = 2, dayOfWeek = 7, name = "第二周", date = "2026-10-18")
        val plan = DaySwapPlan().add(first.date, second.date)!!
        val rows = listOf(ProjectedCourse(first), ProjectedCourse(second))
        val weekOne = plan.projectWeek(rows, 1, setOf(first.date)) { it.date }
        val weekTwo = plan.projectWeek(rows, 2, setOf(second.date)) { it.date }
        assertEquals(listOf(2L), weekOne.map { it.course.id })
        assertEquals(listOf(1L), weekTwo.map { it.course.id })
        assertTrue(weekOne.single().course.isSwapped)
        assertEquals("2026-10-05", first.date)
        assertEquals("2026-10-18", second.date)
    }
}
