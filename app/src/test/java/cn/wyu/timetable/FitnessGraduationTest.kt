package cn.wyu.timetable

import cn.wyu.timetable.data.FitnessGraduation
import cn.wyu.timetable.net.AcademicContent
import cn.wyu.timetable.net.FitnessAcademicYear
import cn.wyu.timetable.net.FitnessRecord
import cn.wyu.timetable.sync.AcademicReadChanges
import org.junit.Assert.*
import org.junit.Test

class FitnessGraduationTest {
    private fun record(year: Int, score: String, enrollment: Int? = 2024) =
        FitnessRecord("${2023 + year}-${2024 + year}学年", listOf("总成绩" to score), enrollmentYear = enrollment)

    @Test fun usesTheRequestedFixedWeightsIndependentOfRecordOrder() {
        val result = FitnessGraduation.calculate(listOf(record(4, "90"), record(1, "60"), record(3, "80"), record(2, "70")))
        assertEquals("80", result.score); assertTrue(result.complete)
        assertEquals("毕业体测分", result.heading); assertEquals("", result.detail)
    }

    @Test fun incompleteYearsShowEarnedContributionInsteadOfRenormalizingTheAverage() {
        val result = FitnessGraduation.calculate(listOf(record(1, "60"), record(2, "90")))
        assertEquals("25", result.score); assertFalse(result.complete)
        assertEquals(listOf(3, 4), result.missing); assertEquals("已获折算分", result.heading)
        assertEquals("尚缺大三、大四成绩", result.detail)
        assertEquals("45", FitnessGraduation.calculate(listOf(record(4, "90"))).score)
    }

    @Test fun missingFreshmanIsNotReassignedFromTheEarliestAvailableRecord() {
        val result = FitnessGraduation.calculate(listOf(record(2, "84"), record(3, "90"), record(4, "92")))
        assertEquals(listOf(1), result.missing); assertEquals("75", result.score)
    }

    @Test fun explicitStudyYearsWorkInOldCachesWithoutEnrollmentMetadata() {
        val result = FitnessGraduation.calculate((1..4).map { FitnessRecord("样例", listOf("年级" to "$it", "标准总分" to "80")) })
        assertTrue(result.complete); assertEquals("80", result.score)
        assertEquals(1, FitnessAcademicYear.studyYear("大学一年级"))
    }

    @Test fun unknownYearIsNotGuessedFromARecordDateOrListPosition() {
        val result = FitnessGraduation.calculate(listOf(record(1, "88", null)))
        assertNull(result.score); assertTrue(result.unidentified); assertFalse(result.complete)
        assertEquals(listOf(1, 2, 3, 4), result.missing)
    }

    @Test fun equalDuplicatesCountOnceButConflictingAnnualScoresNeedConfirmation() {
        assertEquals("10", FitnessGraduation.calculate(listOf(record(1, "60"), record(1, "60.0"))).score)
        val conflict = FitnessGraduation.calculate(listOf(record(1, "60"), record(1, "90"), record(4, "80")))
        assertEquals("40", conflict.score); assertEquals(listOf(1), conflict.conflicting)
        assertTrue(conflict.detail.contains("大一有多份成绩待确认")); assertFalse(conflict.complete)
    }

    @Test fun roundsOnlyTheFinalResultAndPreservesRealZeroScores() {
        assertEquals("86.67", FitnessGraduation.calculate(listOf(record(1, "80"), record(2, "80"), record(3, "90"), record(4, "90"))).score)
        assertEquals("0", FitnessGraduation.calculate((1..4).map { record(it, "0") }).score)
        assertNull(FitnessGraduation.calculate(listOf(record(1, "待测"), record(2, "-1"))).score)
        assertNull(FitnessGraduation.calculate(emptyList()).score)
    }

    @Test fun parsesAcademicYearFormatsWithoutMistakingDatesForFreshmanIdentity() {
        assertEquals(2024, FitnessAcademicYear.year("2024-2025学年第一学期"))
        assertEquals(2024, FitnessAcademicYear.year("202401"))
        assertEquals(2024, FitnessAcademicYear.enrollmentFromProfile("""<input name="rxnf" value="2024"><input name="xh" value="2030123456">"""))
        assertEquals(2024, FitnessAcademicYear.enrollmentFromProfile("""<table><tr><th>入学日期：</th><td>2024-09-01</td></tr></table>"""))
        assertNull(FitnessAcademicYear.enrollmentFromProfile("""<input name="nj" value="2024"><input name="xh" value="2024123456">"""))
        assertNull(FitnessAcademicYear.enrollmentFromProfile("""<input name="rxnf" value="2024"><input name="rxrq" value="2023-09-01">"""))
    }

    @Test fun cacheDecodesEnrollmentAndDailyComparisonCoversTheComputedScore() {
        val body = """{"enrollmentYear":2024,"total":1,"rows":[{"xnmc":"2024-2025学年","zcj":90}]}"""
        val record = AcademicContent.fitness(body, emptyMap()).single()
        assertEquals(2024, record.enrollmentYear)
        assertEquals("15", FitnessGraduation.calculate(listOf(record)).score)
        val changes = AcademicReadChanges.between("FITNESS", body.replace("\"enrollmentYear\":2024,", ""), body)
        assertTrue(changes.any { it.contains("已获折算分 15 分") })
    }
}
