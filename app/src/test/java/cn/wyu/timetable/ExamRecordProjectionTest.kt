package cn.wyu.timetable

import cn.wyu.timetable.data.Exam
import cn.wyu.timetable.data.ExamRecordProjection
import cn.wyu.timetable.data.ExamAssessment
import cn.wyu.timetable.net.AcademicContent
import cn.wyu.timetable.net.GradeRecord
import org.junit.Assert.*
import org.junit.Test

class ExamRecordProjectionTest {
    private fun exam(id: String = "e", semester: String = "202601", task: String = "t") =
        Exam(id, semester, "操作系统", "期末考试", "2026-12-10", "09:00", "11:00", raw = """{"kcrwdm":"$task"}""")
    private fun grade(id: String = "g", semester: String = "202601", task: String = "t") =
        GradeRecord(id, semester, "操作系统", "85", "3", "3.5", "必修", false, taskId = task)

    @Test fun oneCourseCombinesScheduleAndGradeAndRetake() {
        val result = ExamRecordProjection.merge(listOf(exam()), listOf(grade()), mapOf("e" to "补考"),
            listOf(ExamRecordProjection.CourseHint("202601", "操作系统", "t", true)))
        assertEquals(1, result.size); assertNotNull(result.single().exam); assertNotNull(result.single().grade)
        assertEquals(listOf("补考", "重修"), result.single().tags)
    }
    @Test fun differentSemestersAndTeachingTasksNeverJoin() {
        for (other in listOf(grade(semester = "202502"), grade(task = "other"))) {
            val result = ExamRecordProjection.merge(listOf(exam()), listOf(other), emptyMap())
            assertEquals(2, result.size); assertTrue(result.none { it.exam != null && it.grade != null })
        }
    }
    @Test fun multipleExamsOrGradesRemainIndependentWithoutDuplicatedScores() {
        val multipleExams = ExamRecordProjection.merge(listOf(exam(), exam("makeup")), listOf(grade()), emptyMap())
        assertEquals(3, multipleExams.size); assertEquals(1, multipleExams.count { it.grade != null })
        val multipleGrades = ExamRecordProjection.merge(listOf(exam()), listOf(grade(), grade("g2")), emptyMap())
        assertEquals(3, multipleGrades.size)
    }
    @Test fun manualExamsStayIndependentAndRetainTheirTags() {
        val result = ExamRecordProjection.merge(listOf(exam("manual:1")), listOf(grade()), emptyMap(),
            manualTags = mapOf("manual:1" to listOf("考试", "线上", "重修")))
        assertEquals(2, result.size); assertEquals(listOf("线上", "重修"), result.first().tags)
    }
    @Test fun retakeDoesNotLeakAcrossSemestersOrConflictingTeachingClasses() {
        val hints = listOf(ExamRecordProjection.CourseHint("202502", "操作系统", "old", true),
            ExamRecordProjection.CourseHint("202601", "操作系统", "a", true),
            ExamRecordProjection.CourseHint("202601", "操作系统", "b", false))
        val result = ExamRecordProjection.merge(listOf(exam(task = "")), emptyList(), emptyMap(), hints)
        assertFalse(result.single().tags.contains("重修"))
        assertTrue(ExamRecordProjection.merge(listOf(exam(task = "a")), emptyList(), emptyMap(), hints).single().tags.contains("重修"))
    }
    @Test fun failingGradeAloneIsNotRetakeAndExplicitRetakeDoesNotNeedExam() {
        val ordinary = grade().copy(score = "0")
        assertFalse(ExamRecordProjection.merge(emptyList(), listOf(ordinary), emptyMap()).single().tags.contains("重修"))
        assertTrue(ExamRecordProjection.merge(emptyList(), listOf(ordinary.copy(isRetake = true)), emptyMap()).single().tags.contains("重修"))
    }
    @Test fun gradeDecoderPreservesTaskAndExplicitRetakeAlongsideExamState() {
        val result = AcademicContent.grades("""{"total":1,"rows":[{"kcmc":"操作系统","xnxqdm":"202601","kcrwdm":"t","zcj":85,"xzfsmc":"重修报名","ksxzmc":"补考"}]}""").single()
        assertEquals("t", result.taskId); assertTrue(result.isRetake); assertEquals("补考", result.examTag)
    }
    @Test fun sameNameWithDifferentCourseCodesOrExamStatesDoesNotJoin() {
        val source = exam().copy(raw = """{"kcrwdm":"t","kcdm":"c1"}""", kind = "补考")
        assertEquals(2, ExamRecordProjection.merge(listOf(source), listOf(grade().copy(courseCode = "c2")), emptyMap()).size)
        assertEquals(2, ExamRecordProjection.merge(listOf(source), listOf(grade().copy(examTag = "缓考")), emptyMap()).size)
    }

    @Test fun fullWidthPunctuationAndNonBreakingSpacesDoNotSplitOneCourse() {
        val arrangement = exam(task = "").copy(name = "高等数学（下）")
        val score = grade(task = "").copy(name = "高等数学\u00a0(下)")
        val result = ExamRecordProjection.merge(listOf(arrangement), listOf(score), emptyMap())
        assertEquals(1, result.size); assertEquals(score, result.single().grade)
        assertEquals(2, ExamRecordProjection.merge(listOf(arrangement), listOf(score.copy(name = "高等数学(上)")), emptyMap()).size)
    }

    @Test fun matchingTaskOrCourseCodeBridgesDifferentPortalDisplayNames() {
        for (arrangement in listOf(exam().copy(name = "操作系统原理"),
            exam(task = "").copy(name = "操作系统原理", raw = """{"kcdm":"course-1"}"""))) {
            val score = grade().copy(courseCode = "course-1")
            assertEquals(score, ExamRecordProjection.merge(listOf(arrangement), listOf(score), emptyMap()).single().grade)
        }
    }

    @Test fun sameNameTeachingClassesPairByTaskWithoutDependingOnInputOrder() {
        val arrangements = listOf(exam("a", task = "class-a"), exam("b", task = "class-b"))
        val scores = listOf(grade("gb", task = "class-b"), grade("ga", task = "class-a"))
        for (order in listOf(scores, scores.reversed())) {
            val result = ExamRecordProjection.merge(arrangements, order, emptyMap())
            assertEquals(2, result.size)
            assertEquals(listOf("ga", "gb"), result.map { it.grade?.id })
        }
    }

    @Test fun explicitlyMarkedMakeupScoreFindsItsExamAmongMultipleArrangements() {
        val regular = exam("regular").copy(kind = "缓考")
        val makeup = exam("makeup").copy(kind = "补考")
        val score = grade().copy(examTag = "补考")
        val result = ExamRecordProjection.merge(listOf(regular, makeup), listOf(score), emptyMap())
        assertEquals(2, result.size); assertNull(result[0].grade); assertEquals(score, result[1].grade)
    }

    @Test fun identifierMatchWinsOverANameOnlyCandidateWithoutAssigningAScoreTwice() {
        val arrangements = listOf(exam("a", task = "known"), exam("b", task = ""))
        val score = grade(task = "known")
        for (order in listOf(arrangements, arrangements.reversed())) {
            val result = ExamRecordProjection.merge(order, listOf(score), emptyMap())
            assertEquals(2, result.size)
            assertEquals("a", result.single { it.grade != null }.exam?.id)
        }
    }

    @Test fun ambiguousIdentifiersAndConflictingCodesNeverBecomeGreedyMatches() {
        val sameTask = ExamRecordProjection.merge(listOf(exam("a"), exam("b")), listOf(grade()), emptyMap())
        assertEquals(3, sameTask.size); assertTrue(sameTask.none { it.exam != null && it.grade != null })
        val conflict = exam().copy(raw = """{"kcrwdm":"t","kcdm":"other"}""")
        assertEquals(2, ExamRecordProjection.merge(listOf(conflict), listOf(grade().copy(courseCode = "c")), emptyMap()).size)
        assertEquals(2, ExamRecordProjection.merge(listOf(exam()), listOf(grade(semester = "202502")), emptyMap()).size)
    }

    @Test fun calculusMidtermAndFinalAttachTheOverallGradeOnlyToTheFinal() {
        for (part in 1..2) {
            val name = "高等数学A($part)"
            val midterm = exam("mid-$part", task = "calculus-$part").copy(name = name, kind = "期中考试")
            val final = exam("final-$part", task = "calculus-$part").copy(name = name, kind = "期末考试")
            val score = grade(task = "calculus-$part").copy(name = name, score = "86")
            for (order in listOf(listOf(midterm, final), listOf(final, midterm))) {
                val result = ExamRecordProjection.merge(order, listOf(score), emptyMap())
                assertEquals("两场考试保留，但不再产生第三张成绩卡片", 2, result.size)
                assertNull(result.single { it.exam?.id == midterm.id }.grade)
                assertEquals(score, result.single { it.exam?.id == final.id }.grade)
                assertTrue(result.none { it.exam == null })
            }
        }
    }

    @Test fun explicitPortalPhaseOverridesNeitherAnUnknownCodeNorAnotherExplicitPhase() {
        val midterm = exam("mid").copy(kind = "正常考试", raw = """{"kcrwdm":"t","ksaplxmc":"期中考试"}""")
        val final = exam("final").copy(kind = "正常考试", raw = """{"kcrwdm":"t","ksaplxmc":"期末考试"}""")
        assertEquals(ExamAssessment.MIDTERM, ExamAssessment.of(midterm))
        assertEquals(ExamAssessment.FINAL, ExamAssessment.of(final))
        val result = ExamRecordProjection.merge(listOf(midterm, final), listOf(grade()), emptyMap())
        assertEquals("final", result.single { it.grade != null }.exam?.id)
        assertEquals(ExamAssessment.UNKNOWN, ExamAssessment.of(exam().copy(kind = "1", raw = """{"ksaplx":2}""")))
        val conflict = final.copy(kind = "期中考试")
        assertEquals(ExamAssessment.CONFLICTING, ExamAssessment.of(conflict))
        assertTrue(ExamRecordProjection.merge(listOf(conflict), listOf(grade()), emptyMap()).none { it.exam != null && it.grade != null })
    }

    @Test fun aMidtermAloneDoesNotMislabelAnOverallGradeAsItsMidtermScore() {
        val midterm = exam().copy(kind = "期中考试")
        val result = ExamRecordProjection.merge(listOf(midterm), listOf(grade()), emptyMap())
        assertEquals(2, result.size); assertTrue(result.none { it.exam != null && it.grade != null })
    }

    @Test fun twoFinalExamsOrTwoOverallGradesRemainAmbiguousAfterExcludingMidterms() {
        val midterm = exam("mid").copy(kind = "期中考试")
        val first = exam("final-1"); val second = exam("final-2")
        assertEquals(4, ExamRecordProjection.merge(listOf(midterm, first, second), listOf(grade()), emptyMap()).size)
        assertEquals(4, ExamRecordProjection.merge(listOf(midterm, first), listOf(grade("g1"), grade("g2")), emptyMap()).size)
    }

    @Test fun calculusPartsKeepTheirOwnFinalAndGradeInASharedSemester() {
        val arrangements = (1..2).flatMap { part -> listOf(
            exam("mid-$part", task = "").copy(name = "高等数学A($part)", kind = "期中考试"),
            exam("final-$part", task = "").copy(name = "高等数学A($part)", kind = "期末考试")) }
        val scores = (1..2).map { part -> grade("g$part", task = "").copy(name = "高等数学A（$part）", score = "${80 + part}") }
        val result = ExamRecordProjection.merge(arrangements, scores, emptyMap())
        assertEquals(4, result.size)
        assertEquals(listOf("g1", "g2"), result.filter { it.grade != null }.map { it.grade?.id })
        assertTrue(result.filter { it.grade != null }.all { it.exam?.id?.startsWith("final-") == true })
    }
}
