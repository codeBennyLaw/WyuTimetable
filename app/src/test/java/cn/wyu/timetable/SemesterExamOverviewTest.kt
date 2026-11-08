package cn.wyu.timetable

import cn.wyu.timetable.data.Exam
import cn.wyu.timetable.data.ManualAgenda
import cn.wyu.timetable.data.SemesterExamOverview
import cn.wyu.timetable.data.SemesterExamOverview.State
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class SemesterExamOverviewTest {
    private fun exam(id:String,semester:String,date:String="2026-11-06",start:String="09:00",end:String="11:00") =
        Exam(id,semester,id,"期末考试",date,start,end)
    @Test fun onlyTheRealCurrentSemesterIsIncludedEvenWhenOlderExamsAreInTheFuture() {
        val result=SemesterExamOverview.create(listOf(exam("旧学期","202501","2026-12-01"),exam("本学期","202601")),LocalDate.of(2026,11,6))
        assertEquals("202601",result.semester);assertEquals(listOf("本学期"),result.exams.map{it.id})
    }
    @Test fun semesterChangesWithTheCalendarAndDoesNotDependOnAnExamDate() {
        val all=listOf(exam("秋季","202601"),exam("春季","202602","2027-03-01"))
        assertEquals(listOf("秋季"),SemesterExamOverview.create(all,LocalDate.of(2027,1,31)).exams.map{it.id})
        assertEquals(listOf("春季"),SemesterExamOverview.create(all,LocalDate.of(2027,2,1)).exams.map{it.id})
    }
    @Test fun groupsSwitchAtTheExactStartAndEndAndKeepUnscheduledRows() {
        val e=exam("课程","202601")
        val result=SemesterExamOverview.create(listOf(e),LocalDate.of(2026,11,6))
        val start=LocalDate.of(2026,11,6).atTime(9,0).atZone(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli()
        assertEquals(State.UPCOMING,result.state(e,start-1));assertEquals(State.ACTIVE,result.state(e,start))
        assertEquals(State.COMPLETED,result.state(e,start+2*60*60*1000))
        assertEquals(State.UNSCHEDULED,result.state(e.copy(startTime=""),start))
    }

    @Test fun taggedManualExamsJoinTheCurrentSemesterWithoutReplacingOfficialRows() {
        val manual = listOf(
            ManualAgenda(1, "手动考试", "2026-11-10", "08:01", "10:02", "线上", tags = listOf("考试", "补考")),
            ManualAgenda(2, "普通日程", "2026-11-10", "08:00", "09:00"),
            ManualAgenda(3, "下学期考试", "2027-03-01", "08:00", "09:00", tags = listOf("考试")),
            ManualAgenda(4, "无效日期", "错误日期", "08:00", "09:00", tags = listOf("考试")),
            ManualAgenda(5, "相似标签", "2026-11-10", "08:00", "09:00", tags = listOf("模拟考试")))
        val official = exam("教务考试", "202601", "2026-11-11")
        val result = SemesterExamOverview.create(listOf(official), LocalDate.of(2026,11,9), manual = manual)
        assertEquals(listOf("手动考试", "教务考试"), result.exams.map { it.name })
        assertEquals("补考", result.tags["manual:1"])
        assertEquals("08:01", result.exams.first().startTime)
        assertEquals("线上", result.exams.first().location)
        assertEquals(official, result.exams.last())
    }

    @Test fun removingTagsOrMovingTheDateRemovesManualExamFromTheOverview() {
        val task = ManualAgenda(1, "手动考试", "2026-11-10", "08:00", "09:00", tags = listOf("考试"))
        val today = LocalDate.of(2026,11,9)
        fun overview(value: ManualAgenda) = SemesterExamOverview.create(emptyList(), today, manual = listOf(value))
        assertEquals(1, overview(task).exams.size)
        assertTrue(overview(task.copy(tags = listOf("日程"))).exams.isEmpty())
        assertTrue(overview(task.copy(date = "2027-02-01")).exams.isEmpty())
        assertTrue(SemesterExamOverview.create(emptyList(), today, manual = emptyList()).exams.isEmpty())
    }
}
