package cn.wyu.timetable.data

import android.icu.text.Collator
import java.util.Locale

/** 读取本地日程，并按日程页的时间、类型和中文标题顺序排列。 */
internal class AgendaEventReader(
    private val courses: TimetableRepository,
    private val exams: ExamRepository,
    private val tasks: ManualAgendaRepository
) {
    fun read(): List<AgendaEvent> {
        val events = AgendaEvent.fromRecords(courses.displayedDatedCourses(includeConflicts = true), exams.all(), tasks.all())
        val collator = Collator.getInstance(Locale.CHINA).apply { strength = Collator.PRIMARY }
        val order = compareBy<AgendaEvent> { it.start }
            .thenBy {
                when {
                    it.exam -> 0
                    it.manualId != null -> 1
                    else -> 2
                }
            }
            .thenComparator { left, right -> collator.compare(left.title.take(1), right.title.take(1)) }
            .thenComparator { left, right -> collator.compare(left.title, right.title) }
            .thenBy { it.end }
        return AgendaConflictOrder.promote(events.sortedWith(order))
    }
}
