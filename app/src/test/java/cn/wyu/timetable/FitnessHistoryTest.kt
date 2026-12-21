package cn.wyu.timetable

import cn.wyu.timetable.data.FitnessHistory
import cn.wyu.timetable.net.FitnessGender
import cn.wyu.timetable.net.FitnessRecord
import org.junit.Assert.*
import org.junit.Test

class FitnessHistoryTest {
    private fun record(term: String, vararg values: Pair<String, String>, gender: FitnessGender = FitnessGender.UNKNOWN) =
        FitnessRecord(term, values.toList(), gender, term)

    @Test fun alignsOneProjectsFullHistoryAndLeavesMissingResultsEmpty() {
        val projects = FitnessHistory.create(listOf(record("202501", "肺活量" to "4500", "立定跳远" to "230"),
            record("202401", "肺活量" to "4200")))
        assertEquals(listOf("4200", "4500"), projects.single { it.name == "肺活量" }.entries.map { it.result?.value })
        assertEquals(listOf(null, "230"), projects.single { it.name == "立定跳远" }.entries.map { it.result?.value })
    }

    @Test fun differentTotalDefinitionsStayInDifferentProjectHistories() {
        val projects = FitnessHistory.create(listOf(record("202401", "标准总分" to "80"), record("202501", "总评成绩" to "85")))
        assertEquals(listOf("标准总分", "总评成绩"), projects.map { it.name })
        assertNull(projects.first().entries[1].result)
    }

    @Test fun sameSemesterRetestsAreBothKept() {
        val history = FitnessHistory.create(listOf(record("202401", "肺活量" to "4200"), record("202401", "肺活量" to "4500"))).single()
        assertEquals(listOf(1, 2), history.entries.map { it.period.occurrence })
        assertEquals(listOf("4200", "4500"), history.entries.map { it.result?.value })
    }

    @Test fun laterSemestersAppendWithoutChangingEarlierRecordsOrTheProjectIdentity() {
        val first = (2020..2023).map { record("${it}01", "肺活量" to (4200 + it - 2020).toString()) }
        val before = FitnessHistory.create(first).single()
        val after = FitnessHistory.create(first + (2024..2031).map { record("${it}01", "肺活量" to (4200 + it - 2020).toString()) }).single()
        assertEquals(before.key, after.key)
        assertEquals(12, after.entries.size)
        assertEquals(before.entries, after.entries.take(before.entries.size))
        assertEquals("4211", after.entries.last().result!!.value)
    }

    @Test fun maleAndFemaleRunningProjectsRemainSeparateAndKeepDurationFormatting() {
        val histories = FitnessHistory.create(listOf(
            record("202401", "1000米跑成绩" to "04:25", "800米跑成绩" to "03:50", gender = FitnessGender.MALE),
            record("202501", "1000米跑成绩" to "04:20", "800米跑成绩" to "03:40", gender = FitnessGender.FEMALE)))
        assertEquals(setOf("1000米跑", "800米跑"), histories.map { it.name }.toSet())
        assertEquals(listOf("04'25″", null), histories.first { it.name == "1000米跑" }.entries.map { it.result?.value })
        assertEquals(listOf(null, "03'40″"), histories.first { it.name == "800米跑" }.entries.map { it.result?.value })
    }

    @Test fun otherPortalProjectsAlsoKeepTheirHistoryWithoutGuessingTheirVenue() {
        val history = FitnessHistory.create(listOf(record("202401", "投掷成绩" to "12"),
            record("202501", "投掷成绩" to "13"))).single()
        assertEquals("其他项目", history.group)
        assertEquals(listOf("12", "13"), history.entries.map { it.result?.value })
    }

    @Test fun emptyRecordsDoNotCreateAFalseScoreOrPeriod() { assertTrue(FitnessHistory.create(emptyList()).isEmpty()) }
}
