package cn.wyu.timetable

import cn.wyu.timetable.data.AgendaEvent
import cn.wyu.timetable.data.Exam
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

    @Test fun historicalExamTagsAreLoadedOnlyWhileAnExamIsShown() {
        val today = LocalDate.parse(task.date)
        val exam = Exam("fixture", "202601", task.title, "期末", task.date, task.startTime, "17:00", "考场")
        val time = AgendaEvent.from(exam)!!
        var lookups = 0
        fun items(now: Long) = WidgetData.upcoming(emptyList(), today, now, exams = listOf(exam), tasks = listOf(task)) {
            assertEquals(listOf(exam), it)
            lookups++
            mapOf(exam.id to "缓考")
        }.filterIsInstance<WidgetData.Item.CourseRow>()
        assertEquals(listOf("考场", "会议室"), items(time.start).map { it.location })
        assertEquals("考试 · 缓考", items(time.end - 1).first().labels)
        assertEquals(2, lookups)
        assertEquals(listOf("会议室"), items(time.end).map { it.location })
        assertEquals(2, lookups)
    }

    @Test fun dateLabelsCountActualDaysAcrossMonthBoundaries() {
        val future = task.copy(date = "2026-11-13")
        val now = AgendaEvent.from(task)!!.start
        val items = WidgetData.upcoming(emptyList(), LocalDate.parse(task.date), now, tasks = listOf(future))
        assertEquals(WidgetData.Item.Header("32天后", future.date), items.first())
    }
}
