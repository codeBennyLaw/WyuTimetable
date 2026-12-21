package cn.wyu.timetable

import cn.wyu.timetable.data.FitnessComparison
import cn.wyu.timetable.net.FitnessGender
import cn.wyu.timetable.net.FitnessRecord
import org.junit.Assert.*
import org.junit.Test

class FitnessComparisonTest {
    private fun record(term: String, vararg values: Pair<String, String>, gender: FitnessGender = FitnessGender.UNKNOWN) =
        FitnessRecord(term, values.toList(), gender, term)

    @Test fun alignsTheSameProjectAcrossYearsAndLeavesMissingResultsEmpty() {
        val data = FitnessComparison.create(listOf(
            record("202501", "肺活量" to "4500", "立定跳远" to "230"),
            record("202401", "肺活量" to "4200")
        ))
        assertTrue(data.columns.first().title.startsWith("2024"))
        val rows = data.groups.flatMap { it.rows }
        assertEquals(listOf("4200", "4500"), rows.single { it.name == "肺活量" }.results.map { it?.value })
        assertEquals(listOf(null, "230"), rows.single { it.name == "立定跳远" }.results.map { it?.value })
    }

    @Test fun differentTotalDefinitionsStayOnDifferentRows() {
        val data = FitnessComparison.create(listOf(record("202401", "标准总分" to "80"),
            record("202501", "总评成绩" to "85")))
        assertEquals(listOf("标准总分", "总评成绩"), data.groups.single().rows.map { it.name })
        assertNull(data.groups.single().rows.first().results[1])
    }

    @Test fun sameSemesterRetestsAreNotCollapsedIntoOneColumn() {
        val data = FitnessComparison.create(listOf(record("202401", "肺活量" to "4200"),
            record("202401", "肺活量" to "4500")))
        assertEquals(2, data.columns.size)
        assertEquals(listOf(1, 2), data.columns.map { it.occurrence })
        assertEquals(listOf("4200", "4500"), data.groups.single().rows.single().results.map { it?.value })
    }

    @Test fun maleAndFemaleRunningProjectsRemainSeparateAndDurationsKeepTheirFormat() {
        val data = FitnessComparison.create(listOf(
            record("202401", "1000米跑成绩" to "04:25", "800米跑成绩" to "03:50", gender = FitnessGender.MALE),
            record("202501", "1000米跑成绩" to "04:20", "800米跑成绩" to "03:40", gender = FitnessGender.FEMALE)
        ))
        val rows = data.groups.single().rows
        assertEquals(setOf("1000米跑", "800米跑"), rows.map { it.name }.toSet())
        assertEquals(listOf("04'25″", null), rows.first { it.name == "1000米跑" }.results.map { it?.value })
        assertEquals(listOf(null, "03'40″"), rows.first { it.name == "800米跑" }.results.map { it?.value })
    }

    @Test fun emptyRecordsDoNotCreateAFalseScoreOrPeriod() {
        val data = FitnessComparison.create(emptyList())
        assertTrue(data.columns.isEmpty()); assertTrue(data.groups.isEmpty())
    }
}
