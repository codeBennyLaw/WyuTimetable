package cn.wyu.timetable

import cn.wyu.timetable.data.AgendaEvent
import cn.wyu.timetable.data.AgendaHeaderMarkers
import cn.wyu.timetable.data.Exam
import cn.wyu.timetable.data.ManualAgenda
import org.junit.Assert.*
import org.junit.Test

class AgendaHeaderMarkersTest {
    private val task = ManualAgenda(1, "讨论", "2026-10-19", "09:00", "10:00")

    @Test fun onlyExamsAndTaggedManualEventsProduceMarkers() {
        val manual = AgendaEvent.from(task.copy(tags = listOf("项目", "课程")))!!
        val course = manual.copy(manualId = null, customTags = emptyList())
        val noTags = AgendaEvent.from(task.copy(tags = emptyList()))!!
        assertEquals(mapOf(task.date to listOf("项目")),
            AgendaHeaderMarkers.labels(listOf(course, noTags, manual)))
    }

    @Test fun firstLabelUsesTheSameDefaultTagPriorityAsAgenda() {
        val event = AgendaEvent.from(task.copy(tags = listOf("项目", "日程", "线上")))!!
        assertEquals(listOf("日程", "项目", "线上"), event.labels)
        assertEquals(mapOf(task.date to listOf("日程")), AgendaHeaderMarkers.labels(listOf(event)))
    }

    @Test fun examStatusDoesNotReplaceItsFirstExamLabel() {
        val events = listOf("期末", "缓考", "补考").mapIndexed { index, kind ->
            AgendaEvent.from(Exam("$index", "202601", "考试", kind, task.date, "10:00", "11:00"))!!
        }
        assertEquals(mapOf(task.date to listOf("考试")), AgendaHeaderMarkers.labels(events))
    }

    @Test fun eachDateKeepsDistinctFirstLabelsAndRemovingEventsClearsMarkers() {
        val events = listOf(task, task.copy(id = 2),
            task.copy(id = 3, tags = listOf("项目", "线上")),
            task.copy(id = 4, date = "2026-10-20", tags = listOf("线上")))
            .mapNotNull(AgendaEvent::from)
        assertEquals(mapOf(task.date to listOf("日程", "项目"), "2026-10-20" to listOf("线上")),
            AgendaHeaderMarkers.labels(events))
        assertTrue(AgendaHeaderMarkers.labels(emptyList()).isEmpty())
    }
}
