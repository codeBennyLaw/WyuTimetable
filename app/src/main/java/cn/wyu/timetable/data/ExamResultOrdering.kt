package cn.wyu.timetable.data

import cn.wyu.timetable.net.GradeRecord
import java.text.Collator
import java.time.LocalDate
import java.time.LocalTime
import java.util.Locale

/** 只接收已结束记录；有明确考试日期的按原始时间排列，日期缺失的按学期排列。 */
internal object ExamResultOrdering {
    interface Item {
        val title: String
        val semester: String
        val exam: Exam?
        val grade: GradeRecord?
    }
    fun <T : Item> sorted(records: List<T>, mode: GradeSort): List<T> {
        val names = Collator.getInstance(Locale.SIMPLIFIED_CHINESE)
        val date = records.associateWith { it.exam?.date?.let { value -> runCatching { LocalDate.parse(value) }.getOrNull() } }
        val time = records.associateWith { it.exam?.startTime?.let { value -> runCatching { LocalTime.parse(value) }.getOrNull() } }
        val score = records.associateWith { it.grade?.let(GradePresentation::score) }
        return records.sortedWith { a, b ->
            val unpublished = compareValues(
                a.grade?.let(GradePresentation::isPublished) == true,
                b.grade?.let(GradePresentation::isPublished) == true)
            if (unpublished != 0) return@sortedWith unpublished
            val order = when (mode) {
                GradeSort.TIME_ASC, GradeSort.TIME_DESC -> {
                    val left = date[a]; val right = date[b]
                    when {
                        left == null && right != null -> 1
                        left != null && right == null -> -1
                        else -> {
                            val value = if (left == null) a.semester.compareTo(b.semester) else
                                left.compareTo(right!!).takeIf { it != 0 } ?: compareValues(time[a], time[b])
                            if (mode == GradeSort.TIME_DESC) -value else value
                        }
                    }
                }
                GradeSort.NAME_ASC, GradeSort.NAME_DESC -> names.compare(a.title, b.title).let { if (mode == GradeSort.NAME_DESC) -it else it }
                else -> {
                    val left = score[a]; val right = score[b]
                    when { left == null && right != null -> 1; left != null && right == null -> -1
                        left == null -> 0
                        else -> left.compareTo(right!!).let { if (mode == GradeSort.SCORE_DESC) -it else it } }
                }
            }
            order.takeIf { it != 0 } ?: names.compare(a.title, b.title).takeIf { it != 0 }
                ?: b.semester.compareTo(a.semester)
        }
    }
}
