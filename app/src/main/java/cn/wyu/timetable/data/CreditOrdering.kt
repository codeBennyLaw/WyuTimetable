package cn.wyu.timetable.data

import java.math.BigDecimal
import java.text.Collator
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.util.Locale

/** 数值和时间缺失的条目排在末尾，同值按项目名称排列。 */
internal object CreditOrdering {
    fun sorted(rows: List<AcademicRecordRow>, mode: GradeSort): List<AcademicRecordRow> {
        val names = Collator.getInstance(Locale.SIMPLIFIED_CHINESE)
        val byName = Comparator<AcademicRecordRow> { left, right -> names.compare(left.title, right.title) }
        return when (mode) {
            GradeSort.TIME_ASC, GradeSort.TIME_DESC -> {
                val dates = rows.associateWith { row ->
                    try {
                        LocalDate.parse(requireNotNull(row.credit).createdDate)
                    } catch (_: DateTimeParseException) {
                        null
                    }
                }
                val order = valueOrder<LocalDate>(mode == GradeSort.TIME_DESC)
                rows.sortedWith(compareBy(order, dates::get).then(byName))
            }
            GradeSort.SCORE_ASC, GradeSort.SCORE_DESC -> {
                val amounts = rows.associateWith { requireNotNull(it.credit).countedAmount?.toBigDecimal() }
                val order = valueOrder<BigDecimal>(mode == GradeSort.SCORE_DESC)
                rows.sortedWith(compareBy(order, amounts::get).then(byName))
            }
            GradeSort.NAME_ASC -> rows.sortedWith(byName)
            GradeSort.NAME_DESC -> rows.sortedWith(byName.reversed())
        }
    }

    private fun <T : Comparable<T>> valueOrder(descending: Boolean): Comparator<T?> =
        nullsLast(if (descending) reverseOrder<T>() else naturalOrder<T>())
}
