package cn.wyu.timetable

import cn.wyu.timetable.net.TimetableParser
import cn.wyu.timetable.net.compactLocation
import cn.wyu.timetable.net.parseBulk
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class TimetableParserTest {

    @Test
    fun compactPairExpandsToTwoSections() {
        assertEquals(listOf(1, 2), TimetableParser.parsePeriods("0102", "", "", ""))
    }

    @Test
    fun delimitedCodesStaySeparate() {
        assertEquals(listOf(9, 10), TimetableParser.parsePeriods("09,10", "", "", ""))
    }

    @Test
    fun rangeCodesExpand() {
        assertEquals(listOf(3, 4, 5), TimetableParser.parsePeriods("3-5", "", "", ""))
    }

    @Test
    fun timesOnlyUsedWhenCodesMissing() {
        assertEquals(listOf(1, 2), TimetableParser.parsePeriods("", "", "08:15:00", "09:50:00"))
        assertEquals(listOf(3, 4), TimetableParser.parsePeriods("", "", "10:10:00", "11:45:00"))
        assertEquals(listOf(9, 10), TimetableParser.parsePeriods("", "", "19:30:00", "21:05:00"))
    }

    @Test
    fun sectionEndTimesFollowNextStartAndCloseLastSlot() {
        assertEquals(9 * 60 + 4, TimetableParser.sectionEndMinutes(1))
        assertEquals(21 * 60 + 5, TimetableParser.sectionEndMinutes(10))
        assertEquals(10, TimetableParser.timePeriod("20:20:00", endBoundary = true))
    }

    @Test
    fun startTimesMapToOfficialSections() {
        assertEquals(1, TimetableParser.timePeriod("08:15:00"))
        assertEquals(2, TimetableParser.timePeriod("09:05:00"))
        assertEquals(3, TimetableParser.timePeriod("10:10:00"))
        assertEquals(5, TimetableParser.timePeriod("14:30:00"))
        assertEquals(7, TimetableParser.timePeriod("16:25:00"))
        assertEquals(9, TimetableParser.timePeriod("19:30:00"))
    }

    @Test
    fun rowDateWinsOverXq() {
        val row = JSONObject()
            .put("kcmc", "高等数学")
            .put("xq", 3)
            .put("rq", "2026-08-31")
            .put("jcdm2", "0102")
        val dates = mapOf(1 to "2026-08-31", 3 to "2026-09-02")
        val course = TimetableParser.mapCourse(row, dates)
        assertEquals(1, course?.dayOfWeek)
        assertEquals(setOf(1, 2), course?.periods)
    }

    @Test
    fun weekExpressionsParse() {
        assertEquals(setOf(1, 2, 3, 7, 8, 9), TimetableParser.parseWeekSet("1-3,7-9"))
        assertEquals(emptySet<Int>(), TimetableParser.parseWeekSet(""))
    }

    /** The bulk endpoint lists the weeks one by one, in no particular order. */
    @Test
    fun bulkWeekListIsReadAsWritten() {
        assertEquals(setOf(1, 2, 3, 13, 14, 19), TimetableParser.parseWeekSet("2,1,3,13,14,19"))
    }

    @Test
    fun courseMetadataSupportsTypeAndRetakeFlags() {
        val rows = JSONArray().put(
            JSONObject()
                .put("kcmc", "数据库原理")
                .put("xq", 2).put("ps", 1).put("pe", 2).put("zc", "1")
                .put("kclbmc", "必修课").put("sfcx", "1")
        )
        val course = TimetableParser.parseBulk(rows).single()
        assertEquals("必修课", course.courseType)
        assertEquals(true, course.isRetake)
        assertEquals("", course.assessmentMethod)
    }

    @Test
    fun portalCategoryAssessmentAndRetakeSelectionAreIndependent() {
        val row = JSONObject()
            .put("kcmc", "操作系统")
            .put("xq", 1).put("ps", 1).put("pe", 2).put("zc", "1")
            .put("kclbmc", "专业群平台课")
            .put("kcxzmc", "必修")
            .put("khfsmc", "考试")
            .put("xzfsmc", "重修报名")
        val course = TimetableParser.parseBulk(JSONArray().put(row)).single()
        assertEquals("专业群平台课", course.courseType)
        assertEquals("考试", course.assessmentMethod)
        assertEquals(true, course.isRetake)
        row.put("xzfsmc", "预置")
        assertEquals(false, TimetableParser.parseBulk(JSONArray().put(row)).single().isRetake)
    }

    @Test
    fun bulkRowsKeepSectionPairs() {
        val rows = JSONArray().put(
            JSONObject()
                .put("kcmc", "Android开发技术")
                .put("xq", 2)
                .put("ps", "01").put("pe", "02")
                .put("zc", "13,14,16,19")
                .put("qssj", "08:15:00").put("jssj", "09:50:00")
                .put("teaxms", "张三").put("jxcdmc", "北主楼205,北主楼502")
        )
        val course = TimetableParser.parseBulk(rows).single()
        assertEquals(1, course.periodStart)
        assertEquals(2, course.periodEnd)
        assertEquals(setOf(1, 2), course.periods)
        assertEquals(setOf(13, 14, 16, 19), course.weeks)
        // Rooms sharing a building collapse to one prefix instead of repeating it.
        assertEquals("北主楼205/502", course.location)
    }

    @Test
    fun oddEvenWeeksAndUnknownTextAreNotMisread() {
        assertEquals((1..16 step 2).toSet(), TimetableParser.parseWeekSet("1-16(单周)"))
        assertEquals((2..16 step 2).toSet(), TimetableParser.parseWeekSet("1-16双周"))
        assertEquals(emptySet<Int>(), TimetableParser.parseWeekSet("待定1-16"))
        assertEquals(emptySet<Int>(), TimetableParser.parseWeekSet("1-31"))
    }

    private fun bulkRow() = JSONObject()
        .put("kcmc", "测试课程").put("xnxqdm", "202601")
        .put("kcrwdm", "K1").put("jxbdm", "G1")
        .put("xq", 1).put("ps", 1).put("pe", 2).put("zc", "1-2")

    @Test(expected = IllegalArgumentException::class)
    fun missingWeeksRejectSnapshotRatherThanDropCourse() {
        TimetableParser.parseBulk(JSONArray().put(bulkRow().put("zc", "")), "202601")
    }

    @Test(expected = IllegalArgumentException::class)
    fun oneInvalidCourseRejectsWholeSnapshot() {
        TimetableParser.parseBulk(JSONArray().put(bulkRow()).put(bulkRow().put("xq", 0)), "202601")
    }

    @Test(expected = IllegalArgumentException::class)
    fun wrongSemesterRejectsSnapshot() {
        TimetableParser.parseBulk(JSONArray().put(bulkRow()), "202502")
    }

    @Test
    fun bulkFallsBackToSectionCodes() {
        val row = bulkRow().put("ps", JSONObject.NULL).put("pe", JSONObject.NULL).put("jcdm", "0102")
        assertEquals(setOf(1, 2), TimetableParser.parseBulk(JSONArray().put(row)).single().periods)
    }

    @Test(expected = AcademicApiClient.ApiException::class)
    fun missingDataIsNotAnEmptyTimetable() {
        AcademicApiClient.decodeSemesterBody("{\"code\":0}", "202601")
    }

    @Test(expected = AcademicApiClient.ApiException::class)
    fun objectDataIsNotAnEmptyTimetable() {
        AcademicApiClient.decodeSemesterBody("{\"code\":0,\"data\":{}}", "202601")
    }

    @Test
    fun validEnvelopeAndSemesterDecode() {
        val body = JSONObject().put("code", 0).put("data", JSONArray().put(bulkRow())).toString()
        assertEquals(1, AcademicApiClient.decodeSemesterBody(body, "202601").size)
    }

    @Test
    fun roomsInDifferentBuildingsAreNotMangled() {
        assertEquals("北主楼805/综合实验大楼213", compactLocation("北主楼805,综合实验大楼213"))
        assertEquals("北主楼401", compactLocation("北主楼401"))
        assertEquals("", compactLocation(""))
    }
}
