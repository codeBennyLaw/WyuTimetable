package cn.wyu.timetable

import cn.wyu.timetable.data.AgendaEvent
import cn.wyu.timetable.data.ManualAgenda
import cn.wyu.timetable.widget.WidgetData
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class UpcomingWidgetSnapshotTest {
    private val task = ManualAgenda(1, "讨论", "2026-10-12", "16:25", "18:00", "会议室", tags = listOf("项目"))

    @Test fun todayRemainsSelectedUntilLastEventEnds() {
        val tomorrow = task.copy(id = 2, date = "2026-10-13")
        val event = AgendaEvent.from(task)!!
        val today = LocalDate.parse(task.date)
        val active = WidgetData.upcoming(emptyList(), today, event.end - 1, tasks = listOf(task, tomorrow))
        assertEquals(WidgetData.Item.Header("今天", task.date), active.first())
        assertEquals(task.date, (active.last() as WidgetData.Item.CourseRow).date)
        val ended = WidgetData.upcoming(emptyList(), today, event.end, tasks = listOf(task, tomorrow))
        assertEquals(WidgetData.Item.Header("明天", tomorrow.date), ended.first())
        assertEquals(tomorrow.date, (ended.last() as WidgetData.Item.CourseRow).date)
    }

    @Test fun serializedHeaderAndRowsStayOnSameDateAfterBoundary() {
        val event = AgendaEvent.from(task)!!
        val before = WidgetData.upcoming(emptyList(), LocalDate.parse(task.date), event.start, tasks = listOf(task))
        val encoded = WidgetData.encodeSnapshot(before)
        // Adapter uses the captured snapshot even when loading after a time boundary.
        assertEquals(before, WidgetData.decodeSnapshot(encoded))
        assertTrue(WidgetData.upcoming(emptyList(), LocalDate.parse(task.date), event.end, tasks = listOf(task)).isEmpty())
        assertEquals(before, WidgetData.decodeSnapshot(encoded))
        assertTrue(WidgetData.decodeSnapshot(WidgetData.encodeSnapshot(emptyList())).isEmpty())
    }

    @Test fun dateLabelsCountActualDaysAcrossMonthBoundaries() {
        val future = task.copy(date = "2026-11-13")
        val now = AgendaEvent.from(task)!!.start
        val items = WidgetData.upcoming(emptyList(), LocalDate.parse(task.date), now, tasks = listOf(future))
        assertEquals(WidgetData.Item.Header("32天后", future.date), items.first())
    }
}
