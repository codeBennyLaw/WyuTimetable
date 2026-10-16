package cn.wyu.timetable

import org.junit.Assert.*
import org.junit.Test

class CourseColorSlotsTest {
    @Test fun coursesBeyondThePaletteReceiveDifferentColorsInOneBatch() {
        val names = (1..80).map { "课程$it" }
        val slots = CourseColorSlots.assign(names, 12)
        assertEquals(names.size, slots.size)
        assertEquals(names.size, slots.values.toSet().size)
    }

    @Test fun previouslyFullPaletteDoesNotMakeAnOlderSemesterOneColor() {
        val recent = CourseColorSlots.assign((1..12).map { "新学期$it" }, 12)
        val older = (1..10).map { "旧学期$it" }
        val slots = CourseColorSlots.assign(older, 12, recent)
        assertEquals(older.size, older.map { slots.getValue(it) }.toSet().size)
        recent.forEach { (name, slot) -> assertEquals(slot, slots[name]) }
    }

    @Test fun conflictChangesAndLaterCoursesKeepTheExistingAssignments() {
        val initial = CourseColorSlots.assign((1..15).map { "课程$it" }, 12)
        val switched = CourseColorSlots.assign(listOf("课程2", "替换课A", "替换课B"), 12, initial)
        initial.forEach { (name, slot) -> assertEquals(slot, switched[name]) }
        assertEquals(switched.size, switched.values.toSet().size)
        assertEquals(switched, CourseColorSlots.assign(listOf("课程1"), 12, switched))
    }

    @Test fun hashCollisionsAndInputOrderDoNotProduceDuplicateColors() {
        assertEquals("Aa".hashCode(), "BB".hashCode())
        val names = listOf("Aa", "BB", "课程")
        val slots = CourseColorSlots.assign(names, 12)
        assertEquals(names.size, slots.values.toSet().size)
        assertEquals(slots, CourseColorSlots.assign(names.reversed(), 12))
    }
}
