package cn.wyu.timetable

import cn.wyu.timetable.data.StoredCourse
import cn.wyu.timetable.data.VisibleCourseCount
import org.junit.Assert.assertEquals
import org.junit.Test

class VisibleCourseCountTest {
    private fun row(name: String) = StoredCourse(
        semester = "202601", week = 1, dayOfWeek = 1,
        periodStart = 1, periodEnd = 2, periods = setOf(1, 2), name = name
    )

    @Test
    fun repeatedWeeksTeachersAndPortalIdsCountOnce() {
        val rows = listOf(
            row("Linear Algebra").copy(teacher = "A", raw = "{\"kcrwdm\":\"1\",\"jxbdm\":\"a\"}"),
            row("Linear Algebra").copy(week = 2, teacher = "B", raw = "{\"kcrwdm\":\"2\",\"jxbdm\":\"b\"}"),
            row("Linear Algebra").copy(dayOfWeek = 3, origin = StoredCourse.ORIGIN_MANUAL)
        )
        assertEquals(1, VisibleCourseCount.count(rows))
    }

    @Test
    fun normalizesWhitespaceAndIgnoresBlankNames() {
        assertEquals(1, VisibleCourseCount.count(listOf(
            row("  Linear\tAlgebra\n"), row("　Linear   Algebra　"),
            row("Linear Algebra"), row("\t　 ")
        )))
    }

    @Test
    fun countsEditedSavedNameAndManualRowsButNotTombstones() {
        val original = row("Original").copy(raw = "{\"kcrwdm\":\"1\"}")
        assertEquals(3, VisibleCourseCount.count(listOf(
            original,
            original.copy(name = "Renamed", userState = StoredCourse.STATE_EDITED),
            row("Manual").copy(origin = StoredCourse.ORIGIN_MANUAL),
            row("Deleted").copy(userState = StoredCourse.STATE_DELETED)
        )))
    }

    @Test
    fun allDeletedOrEmptyHasZeroCourses() {
        assertEquals(0, VisibleCourseCount.count(emptyList()))
        assertEquals(0, VisibleCourseCount.count(listOf(
            row("Removed").copy(userState = StoredCourse.STATE_DELETED)
        )))
    }
}
