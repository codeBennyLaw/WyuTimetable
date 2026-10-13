package cn.wyu.timetable

import cn.wyu.timetable.data.AgendaConflictOrder
import cn.wyu.timetable.data.AgendaEvent
import org.junit.Assert.*
import org.junit.Test

class AgendaConflictOrderTest {
    private fun event(name: String, id: Long, preferred: Boolean = false) = AgendaEvent("2026-10-14",
        name, "", 1, 2, false, semester = "202601", conflictGroup = "group", preferredInConflict = preferred, courseId = id)

    @Test fun preferredCourseMovesFirstAndOtherEventsKeepTheirSlots() {
        val a = event("A", 1); val b = event("B", 2); val c = event("C", 3, true)
        val exam = AgendaEvent("2026-10-14", "考试", "", 1, 2, true)
        val normal = event("普通课", 4).copy(conflictGroup = "")
        val original = listOf(a, exam, b, normal, c)
        assertEquals(listOf(c, exam, a, normal, b), AgendaConflictOrder.promote(original))
        assertEquals(listOf(a, exam, b, normal, c.copy(preferredInConflict = false)),
            AgendaConflictOrder.promote(original.map { it.copy(preferredInConflict = false) }))
    }

    @Test fun selectionsStayWithinTheirDateSemesterAndConflictGroup() {
        val a = event("A", 1)
        val otherDay = event("明天", 2, true).copy(date = "2026-10-15")
        val otherSemester = event("另一学期", 3, true).copy(semester = "202501")
        val otherGroup = event("另一组", 4, true).copy(conflictGroup = "other")
        val original = listOf(a, otherDay, otherSemester, otherGroup)
        assertEquals(original, AgendaConflictOrder.promote(original))
    }
}
