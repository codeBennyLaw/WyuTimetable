package cn.wyu.timetable

import cn.wyu.timetable.data.AgendaEvent
import cn.wyu.timetable.data.AgendaTimeline
import org.junit.Assert.assertEquals
import org.junit.Test

class AgendaTimelineTest {
    private val event = AgendaEvent(
        date = "2026-10-11", title = "数据结构", location = "A101",
        start = 1_000L, end = 2_000L, exam = false
    )

    @Test
    fun phaseChangesAtStartAndEnd() {
        assertEquals(AgendaTimeline.UPCOMING, AgendaTimeline.phase(event, 999L))
        assertEquals(AgendaTimeline.ACTIVE, AgendaTimeline.phase(event, 1_000L))
        assertEquals(AgendaTimeline.COMPLETED, AgendaTimeline.phase(event, 2_000L))
    }

    @Test
    fun nextBoundaryAndStateKeyFollowCurrentTime() {
        assertEquals(1_000L, AgendaTimeline.nextBoundary(listOf(event), 0L))
        assertEquals(2_000L, AgendaTimeline.nextBoundary(listOf(event), 1_000L))
        assertEquals(Long.MAX_VALUE, AgendaTimeline.nextBoundary(listOf(event), 2_000L))
        val before = AgendaTimeline.stateKey(listOf(event), 999L)
        val active = AgendaTimeline.stateKey(listOf(event), 1_000L)
        assertEquals(false, before == active)
    }
}
