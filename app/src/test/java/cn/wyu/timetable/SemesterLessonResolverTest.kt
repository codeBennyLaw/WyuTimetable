package cn.wyu.timetable

import cn.wyu.timetable.net.PortalWeekCalendar
import cn.wyu.timetable.net.TimetableParser
import cn.wyu.timetable.net.parseBulk
import cn.wyu.timetable.sync.CourseKeys
import cn.wyu.timetable.sync.PortalCourseExpansion
import cn.wyu.timetable.sync.SemesterLessonResolver
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class SemesterLessonResolverTest {
    // 真机接口的结构：没有 teaxm/zdjxcdmc，批量响应将三个周次的字段合在一起。
    private fun row(weeks: String = "11,1,2", teacher: String = "甲,乙", room: String = "北主楼401,北主楼604",
        day: Int = 5, start: Int = 3, task: String = "android", sequence: String = "3,6,9") = JSONObject().apply {
        put("xnxqdm", "202601"); put("kcrwdm", task); put("jxbdm", "class")
        put("kcmc", "Android开发技术"); put("zc", weeks); put("xq", day); put("ps", start); put("pe", start + 1)
        put("qssj", "10:10"); put("jssj", "11:45"); put("kxh", sequence)
        put("teaxms", teacher); put("jxcdmc", room)
    }
    private fun parse(vararg rows: JSONObject) = TimetableParser.parseBulk(JSONArray(rows.toList()), "202601")
    private fun weekly(week: Int, day: Int = 5, start: Int = 3) = parse(row(week.toString(),
        if (week == 11) "乙" else "甲", if (week == 11) "北主楼401" else "北主楼604", day, start,
        sequence = mapOf(1 to "3", 2 to "6", 11 to "9").getValue(week)))

    @Test fun actualGroupedFieldsAreResolvedPerWeekAndEachWeekIsFetchedOnlyOnce() {
        val requests = mutableListOf<Int>()
        val bulk = parse(row(), row(day = 3, start = 1))
        val result = SemesterLessonResolver.resolve(bulk) { week -> requests += week; weekly(week) }
        assertEquals(listOf(1, 2, 11), requests)
        val friday = result.single { it.weeks == setOf(11) }
        assertEquals("乙", friday.teacher); assertEquals("北主楼401", friday.location)
        assertEquals("9", friday.sequenceForWeek(11))
        assertEquals(3, result.size)
        val expanded = PortalCourseExpansion.expand("202601", result, PortalWeekCalendar(LocalDate.of(2026, 8, 31), true))
        assertEquals("2026-11-13", expanded.single { it.week == 11 }.date)
        assertEquals(CourseKeys.sourceIdentity("202601", 11, 5, 3, friday.name, bulk[0].raw),
            expanded.single { it.week == 11 }.identityKey)
    }

    @Test fun singleTeacherAndRoomKeepTheBulkFastPath() {
        val bulk = parse(row(teacher = "甲", room = "北主楼401"))
        assertSame(bulk, SemesterLessonResolver.resolve(bulk) { error("无需补查") })
    }

    @Test fun otherClassesAndUnresolvedWeeksRetainTheirSequenceAndMetadata() {
        val bulk = parse(row(), row("1,2,3,11", "乙", "北主楼505", day = 1, start = 1, sequence = "1,4,7,10"),
            row(task = "other", teacher = "丙", room = "北主楼204"))
        val result = SemesterLessonResolver.resolve(bulk) { weekly(it) }
        assertEquals(bulk.last(), result.single { CourseKeys.portalCourse(it.raw) == "other" })
        val monday = result.single { it.dayOfWeek == 1 }
        assertEquals(setOf(3), monday.weeks); assertEquals("7", monday.sequenceForWeek(3))
        assertEquals("北主楼505", monday.location)
    }

    @Test fun weeklyCancellationAndMovedSlotsReplaceTheWholeClassWeek() {
        val result = SemesterLessonResolver.resolve(parse(row())) { if (it == 2) emptyList() else weekly(it, day = 7, start = 5) }
        assertEquals(setOf(1, 11), result.flatMap { it.weeks }.toSet())
        assertTrue(result.all { it.dayOfWeek == 7 && it.periodStart == 5 })
        val rows = PortalCourseExpansion.expand("202601", result, PortalWeekCalendar(LocalDate.of(2026, 8, 31), true))
        assertEquals("2026-11-08", rows.single { it.week == 10 }.date)
    }

    @Test fun wrongWeekIsRejectedInsteadOfSilentlyUsingTheAggregate() {
        assertThrows(IllegalArgumentException::class.java) {
            SemesterLessonResolver.resolve(parse(row())) { weekly(11) }
        }
    }

    @Test fun partialNetworkFailureDoesNotReturnAPartiallyResolvedSemester() {
        assertThrows(IllegalStateException::class.java) {
            SemesterLessonResolver.resolve(parse(row())) { if (it == 2) error("offline") else weekly(it) }
        }
    }
}
