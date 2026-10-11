package cn.wyu.timetable

import cn.wyu.timetable.data.AgendaCountdown
import cn.wyu.timetable.data.AgendaEvent
import cn.wyu.timetable.data.AgendaTimeline
import cn.wyu.timetable.data.ManualAgenda
import cn.wyu.timetable.widget.WidgetData
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class ManualAgendaTest {
    private val task = ManualAgenda(12, "项目讨论", "2026-10-12", "09:00", "10:00", notes = "带上笔记")

    @Test fun invalidTasksCannotBecomeAgendaEvents() {
        assertNotNull(task.copy(title = " ").validationError())
        assertNotNull(task.copy(date = "2026-02-30").validationError())
        assertNotNull(task.copy(startTime = "25:00").validationError())
        assertNotNull(task.copy(endTime = "09:00").validationError())
        assertNull(AgendaEvent.from(task.copy(endTime = "08:00")))
    }

    @Test fun personalTaskKeepsIdentityAndDoesNotGetCourseLabels() {
        val event = AgendaEvent.from(task)!!
        assertEquals(12L, event.manualId)
        assertEquals(listOf("日程"), event.labels)
        assertEquals("带上笔记", event.notes)
        assertEquals(AgendaTimeline.UPCOMING, AgendaTimeline.phase(event, event.start - 1))
        assertEquals(AgendaTimeline.ACTIVE, AgendaTimeline.phase(event, event.start))
        assertEquals(AgendaTimeline.COMPLETED, AgendaTimeline.phase(event, event.end))
        assertEquals("距离下一项日程", AgendaCountdown.select(listOf(event), event.start - 1)?.label)
        assertEquals("距离日程结束", AgendaCountdown.select(listOf(event), event.start)?.label)
    }

    @Test fun personalTasksAppearInRecentWidgetAndDisappearAfterEnding() {
        val event = AgendaEvent.from(task)!!
        val items = WidgetData.upcoming(emptyList(), LocalDate.parse(task.date), event.start,
            tasks = listOf(task))
        assertEquals("今天", (items.first() as WidgetData.Item.Header).label)
        val row = items.last() as WidgetData.Item.CourseRow
        assertEquals(task.title, row.name)
        assertEquals("日程", row.labels)
        assertEquals(task.date, row.date)
        assertTrue(WidgetData.upcoming(emptyList(), LocalDate.parse(task.date), event.end,
            tasks = listOf(task)).isEmpty())
    }
}
