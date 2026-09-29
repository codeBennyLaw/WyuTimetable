package cn.wyu.timetable

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CourseColorSlotsTest {
    @Test fun collisionsUseDifferentSlotsAndAreStableAcrossOrder() {
        val courses = listOf("Aa", "BB", "高等数学", "大学英语", "数据结构", "物理")
        val first = CourseColorSlots.assign(courses, 5)
        assertEquals(first, CourseColorSlots.assign(courses.reversed(), 5))
        assertEquals(courses.size, first.values.toSet().size)
        assertTrue(first.values.count { it < 5 } == 5)
    }

    @Test fun multipleCardsOfSameCourseKeepOneColor() {
        val slots = CourseColorSlots.assign(listOf("高数", "英语", "高数"), 12)
        assertEquals(2, slots.size)
        assertEquals(2, slots.values.toSet().size)
    }
}
