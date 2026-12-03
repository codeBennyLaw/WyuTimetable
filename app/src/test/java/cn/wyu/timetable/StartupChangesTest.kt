package cn.wyu.timetable

import cn.wyu.timetable.data.Exam
import cn.wyu.timetable.sync.*
import org.junit.Assert.*
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

class StartupChangesTest {
    @Test fun academicBatchWaitsForAllThreeSourcesAndKeepsHistoricalExams() {
        val academic = AcademicChangeSnapshot("owner", "GRADES", null, "body", listOf("变更：成绩"), "hash")
        val historical = exams.copy(semester = "202502")
        val batch = StartupChangeBatch(includeAcademic = true)
        assertNull(batch.completeExamSnapshots(listOf(exams, historical)))
        assertNull(batch.completeSchedule(schedule))
        val combined = batch.completeAcademic(listOf(academic))!!
        assertEquals(listOf(exams, historical), combined.examSnapshots)
        assertEquals(listOf(academic), combined.academic)
        assertNull(batch.completeAcademic(emptyList()))
        val saved = mutableListOf<String>()
        assertTrue(combined.update({ true }, { saved += it.semester }, { saved += it.single().kind }))
        assertEquals(listOf("202601", "202502", "GRADES"), saved)
    }
    private val schedule = ScheduleChangeSnapshot("202601", "本学期", "schedule", listOf("变更：课程教室"))
    private val exam = Exam("exam", "202601", "数据库", "期末考试", "2027-01-04", "08:15", "09:50")
    private val exams = ExamChangeSnapshot(exam.semester, "exams", listOf(exam),
        ExamChanges(listOf(exam), emptyList(), emptyList()))

    @Test fun waitsForBothChecksRegardlessOfCompletionOrder() {
        val scheduleFirst = StartupChangeBatch()
        assertNull(scheduleFirst.completeSchedule(schedule))
        assertEquals(StartupChanges(schedule, exams), scheduleFirst.completeExams(exams))
        val examsFirst = StartupChangeBatch()
        assertNull(examsFirst.completeExams(exams))
        assertEquals(StartupChanges(schedule, exams), examsFirst.completeSchedule(schedule))
    }

    @Test fun failedOrSkippedCheckDoesNotLoseTheOtherResult() {
        val batch = StartupChangeBatch()
        assertNull(batch.completeExams(null))
        assertEquals(StartupChanges(schedule, null), batch.completeSchedule(schedule))
        val other = StartupChangeBatch()
        assertNull(other.completeSchedule(null))
        assertEquals(StartupChanges(null, exams), other.completeExams(exams))
    }

    @Test fun emptyResultsDoNotProduceAChangePrompt() {
        val batch = StartupChangeBatch()
        batch.completeSchedule(schedule.copy(lines = emptyList()))
        assertFalse(batch.completeExams(exams.copy(changes = ExamChanges(emptyList(), emptyList(), emptyList())))!!.hasChanges)
    }

    @Test fun deliversOnlyOnceAndDoesNotReplaceCompletedChecks() {
        val batch = StartupChangeBatch()
        batch.completeSchedule(schedule)
        assertNull(batch.completeSchedule(null))
        assertEquals(schedule, batch.completeExams(exams)!!.schedule)
        assertNull(batch.completeExams(exams))
        assertNull(batch.completeSchedule(schedule))
    }

    @Test fun concurrentCompletionsStillDeliverOneCombinedResult() {
        repeat(100) {
            val batch = StartupChangeBatch()
            val start = CountDownLatch(1)
            val results = Collections.synchronizedList(mutableListOf<StartupChanges>())
            val courseThread = thread { start.await(); batch.completeSchedule(schedule)?.let(results::add) }
            val examThread = thread { start.await(); batch.completeExams(exams)?.let(results::add) }
            start.countDown()
            courseThread.join()
            examThread.join()
            assertEquals(listOf(StartupChanges(schedule, exams)), results)
        }
    }

    @Test fun combinedUpdateAppliesBothCapturedSnapshotsForTheSameSemester() {
        val refreshed = mutableListOf<ScheduleChangeSnapshot>()
        val saved = mutableListOf<ExamChangeSnapshot>()
        assertTrue(StartupChanges(schedule, exams).update({ refreshed += it; true }, saved::add))
        assertEquals(listOf(schedule), refreshed)
        assertEquals(listOf(exams), saved)
    }

    @Test fun rejectedRefreshDoesNotSaveExamsOrReportSuccess() {
        assertFalse(StartupChanges(schedule, exams).update({ false }, { fail("刷新被占用时不执行后续更新") }))
    }

    @Test fun examOnlyAndDifferentSemesterUpdatesAreNotDropped() {
        val saved = mutableListOf<ExamChangeSnapshot>()
        assertTrue(StartupChanges(null, exams).update({ fail("无需刷新课表"); false }, saved::add))
        val otherSemester = schedule.copy(semester = "202502")
        assertTrue(StartupChanges(otherSemester, exams).update({ true }, saved::add))
        assertEquals(listOf(exams, exams), saved)
    }
}
