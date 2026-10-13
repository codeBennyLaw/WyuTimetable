package cn.wyu.timetable

import cn.wyu.timetable.data.AgendaEvent
import cn.wyu.timetable.data.StoredCourse
import cn.wyu.timetable.net.TaskMetadata
import cn.wyu.timetable.sync.SyncMerger
import org.junit.Assert.*
import org.junit.Test

class AttendanceExemptionTest {
    private fun course() = StoredCourse(id = 1, semester = "202601", week = 1,
        dayOfWeek = 1, periodStart = 1, periodEnd = 2, periods = setOf(1, 2),
        name = "高数", date = "2026-10-14", startTime = "08:15", endTime = "09:50",
        identityKey = "v2:test", contentHash = "same", isRetake = true)

    @Test fun onlyVerifiedRetakeExemptionGetsLabel() {
        val course = course()
        assertFalse("免听" in AgendaEvent.from(course)!!.labels)
        assertEquals(listOf("课程", "重修", "免听", "线上"),
            AgendaEvent.from(course.copy(isAttendanceExempt = true))!!.labels)
        assertFalse("免听" in AgendaEvent.from(course.copy(isAttendanceExempt = false))!!.labels)
        assertFalse("免听" in AgendaEvent.from(course.copy(isRetake = false, isAttendanceExempt = true))!!.labels)
    }

    @Test fun taskFieldIsStrictAndMatchedByTaskAndGroup() {
        val rows = TaskMetadata.decode("""{"rows":[
            {"kcrwdm":"a","jxbdm":"x","xzfsmc":"重修报名","ismt":"1"},
            {"kcrwdm":"a","jxbdm":"y","xzfsmc":"重修报名","ismt":0},
            {"kcrwdm":"b","jxbdm":"x","ismt":"未知"},
            {"kcrwdm":"c","jxbdm":"x"}]}""", "202601")
        assertEquals(true, rows["a" to "x"]!!.isAttendanceExempt)
        assertEquals(false, rows["a" to "y"]!!.isAttendanceExempt)
        assertNull(rows["b" to "x"]!!.isAttendanceExempt)
        assertNull(rows["c" to "x"]!!.isAttendanceExempt)
        val conflicts = TaskMetadata.decode("""{"rows":[
            {"kcrwdm":"a","jxbdm":"x","ismt":"1"},
            {"kcrwdm":"a","jxbdm":"x","ismt":"0"}]}""", "202601")
        assertTrue(conflicts.isEmpty())
    }

    @Test fun syncUpdatesExemptionAloneAndRetainsItWhenUnknown() {
        val course = course()
        val exempt = course.copy(isAttendanceExempt = true)
        assertEquals(true, SyncMerger.merge(listOf(course), listOf(exempt)).update.single().isAttendanceExempt)
        assertEquals(false, SyncMerger.merge(listOf(exempt),
            listOf(course.copy(isAttendanceExempt = false))).update.single().isAttendanceExempt)
        assertTrue(SyncMerger.merge(listOf(exempt), listOf(course)).update.isEmpty())
        assertEquals(true, SyncMerger.merge(listOf(exempt),
            listOf(course.copy(name = "新名称"))).update.single().isAttendanceExempt)
    }
}
