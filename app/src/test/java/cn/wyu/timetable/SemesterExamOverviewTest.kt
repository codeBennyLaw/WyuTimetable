package cn.wyu.timetable

import cn.wyu.timetable.data.Exam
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
}
