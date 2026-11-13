package cn.wyu.timetable.data

import cn.wyu.timetable.net.FitnessAcademicYear
import cn.wyu.timetable.net.FitnessRecord
import java.math.BigDecimal
import java.math.RoundingMode

/** 按四个年级的固定权重折算；缺项保持缺项，不将当前均分伪装成毕业成绩。 */
internal object FitnessGraduation {
    data class Result(val score: String?, val missing: List<Int>, val conflicting: List<Int>, val unidentified: Boolean) {
        val complete get() = missing.isEmpty() && conflicting.isEmpty() && !unidentified
        val heading get() = if (complete) "毕业体测分" else "已获折算分"
        val detail get() = buildList {
            if (missing.isNotEmpty()) add("尚缺${missing.joinToString("、") { yearName(it) }}成绩")
            if (conflicting.isNotEmpty()) add("${conflicting.joinToString("、") { yearName(it) }}有多份成绩待确认")
            if (unidentified) add("部分记录年级待确认")
        }.joinToString("；")
    }

    private fun yearName(year: Int) = listOf("大一", "大二", "大三", "大四")[year - 1]

    fun calculate(records: List<FitnessRecord>): Result {
        val scores = mutableMapOf<Int, MutableSet<BigDecimal>>()
        var unidentified = false
        for (record in records) {
            val explicit = record.fields.filter { it.first in setOf("年级", "测试年级", "年级名称") }
                .mapNotNull { FitnessAcademicYear.studyYear(it.second) }.distinct()
            val year = when {
                explicit.size == 1 -> explicit.single()
                explicit.size > 1 -> null
                else -> FitnessAcademicYear.studyYear(record.title) ?: record.enrollmentYear?.let { enrollment ->
                    val years = (listOfNotNull(FitnessAcademicYear.year(record.title)) + record.fields
                        .filter { it.first in setOf("学年", "学期", "学年学期") }.mapNotNull { FitnessAcademicYear.year(it.second) }).distinct()
                    years.singleOrNull()?.let { it - enrollment + 1 }?.takeIf { it in 1..4 }
                }
            }
            if (year == null) { unidentified = true; continue }
            val total = FitnessPresentation.of(record).total.trim().removeSuffix("分").trim().toBigDecimalOrNull()
                ?.takeIf { it >= BigDecimal.ZERO }
            if (total != null) scores.getOrPut(year) { mutableSetOf() }.add(total.stripTrailingZeros())
        }
        val conflicting = scores.filterValues { it.size > 1 }.keys.sorted()
        val available = scores.filterValues { it.size == 1 }.mapValues { it.value.single() }
        // 先合并前三年的分子再除，避免每项先舍入引入累计误差。
        val numerator = (1..3).fold(BigDecimal.ZERO) { sum, year -> sum + (available[year] ?: BigDecimal.ZERO) } +
            (available[4] ?: BigDecimal.ZERO).multiply(BigDecimal(3))
        val score = if (available.isEmpty()) null else numerator.divide(BigDecimal(6), 2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
        return Result(score, (1..4).filter { it !in scores }, conflicting, unidentified)
    }
}
