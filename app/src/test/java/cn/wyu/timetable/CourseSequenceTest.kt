package cn.wyu.timetable

import cn.wyu.timetable.net.TimetableParser
import cn.wyu.timetable.net.parseBulk
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Test

class CourseSequenceTest {
    @Test fun mapsEachCourseSequenceToItsTeachingWeek() {
        val rows = JSONArray("""[{"kcmc":"高数","xq":"2","ps":"1","pe":"2","zc":"1,3,5","kxh":"01,03,05"}]""")
        val course = TimetableParser.parseBulk(rows).single()
        assertEquals("01", course.sequenceForWeek(1))
        assertEquals("03", course.sequenceForWeek(3))
        assertEquals("05", course.sequenceForWeek(5))
        assertEquals("", course.sequenceForWeek(2))
    }

    @Test fun keepsSingleSequenceAndHidesAmbiguousLists() {
        assertEquals("07", TimetableParser.courseSequenceForWeek("07", setOf(1, 2), 2))
        assertEquals("2", TimetableParser.courseSequenceForWeek("1；2", setOf(1, 2), 2))
        assertEquals("3-4", TimetableParser.courseSequenceForWeek("1-2,3-4", setOf(1, 2), 2))
        assertEquals("02", TimetableParser.courseSequenceForWeek("[\"01\",\"02\"]", setOf(1, 2), 2))
        assertEquals("", TimetableParser.courseSequenceForWeek("1,2,3", setOf(1, 2), 2))
        assertEquals("", TimetableParser.courseSequenceForWeek("1,2", emptySet(), 1))
    }

    @Test fun sortsNumericSequencesBeforeMappingTeachingWeeks() {
        val rows = JSONArray("""[{"kcmc":"高数","xq":"2","ps":"1","pe":"2","zc":"1,2,3","kxh":"1,18,2"}]""")
        val course = TimetableParser.parseBulk(rows).single()
        assertEquals("1", course.sequenceForWeek(1))
        assertEquals("2", course.sequenceForWeek(2))
        assertEquals("18", course.sequenceForWeek(3))
        assertEquals("3-4", TimetableParser.courseSequenceForWeek("1-2,3-4", setOf(1, 2), 2))
    }
}
