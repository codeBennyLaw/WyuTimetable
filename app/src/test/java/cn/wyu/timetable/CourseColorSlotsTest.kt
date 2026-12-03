package cn.wyu.timetable

import org.junit.Assert.*
import org.junit.Test
import cn.wyu.timetable.ui.timetable.CourseColorSlots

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

    @Test fun slidingWeekWindowsKeepColorsWhenAWeekIsRebuiltFromAnotherPage() {
        val semesterSlots = CourseColorSlots.assign(
            listOf("本周课程", "上周课程", "下周课程"),
            CourseColorSlots.DEFAULT_PALETTE_SIZE
        )
        val nextWindow = CourseColorSlots.assign(
            listOf("本周课程", "下周课程", "再下一周课程"),
            CourseColorSlots.DEFAULT_PALETTE_SIZE,
            semesterSlots
        )
        val returnedWindow = CourseColorSlots.assign(
            listOf("上周课程", "本周课程", "下周课程"),
            CourseColorSlots.DEFAULT_PALETTE_SIZE,
            nextWindow
        )
        listOf("上周课程", "本周课程", "下周课程").forEach { name ->
            assertEquals("同一学期换周后应保留课程颜色", semesterSlots.getValue(name), returnedWindow.getValue(name))
        }
    }

    @Test fun hashCollisionsAndInputOrderDoNotProduceDuplicateColors() {
        assertEquals("Aa".hashCode(), "BB".hashCode())
        val names = listOf("Aa", "BB", "课程")
        val slots = CourseColorSlots.assign(names, 12)
        assertEquals(names.size, slots.values.toSet().size)
        assertEquals(slots, CourseColorSlots.assign(names.reversed(), 12))
    }
}
