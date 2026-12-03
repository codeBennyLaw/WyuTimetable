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
        return sorted(events)
    }

    fun readBetween(first: String, last: String): Map<String, List<AgendaEvent>> =
        AgendaEvent.fromRecords(courses.agendaCoursesBetween(first, last), exams.between(first, last), tasks.between(first, last))
            .groupBy(AgendaEvent::date).mapValues { (_, events) -> sorted(events) }

    fun refreshDates(eventsByDate: Map<String, List<AgendaEvent>>, dates: Set<String>): Map<String, List<AgendaEvent>> =
        eventsByDate.toMutableMap().apply {
            for (date in dates) {
                val events = readBetween(date, date)[date]
                if (events.isNullOrEmpty()) remove(date) else put(date, events)
            }
        }

    fun refreshManualDates(eventsByDate: Map<String, List<AgendaEvent>>, dates: Set<String>): Map<String, List<AgendaEvent>> {
        val manual = tasks.onDates(dates).mapNotNull(AgendaEvent::from).groupBy { it.date }
        return eventsByDate.toMutableMap().apply {
            for (date in dates) {
                val existing = get(date).orEmpty().filter { it.manualId == null }
                val events = sorted(existing + manual[date].orEmpty())
                if (events.isEmpty()) remove(date) else put(date, events)
            }
        }
    }

    private fun sorted(events: List<AgendaEvent>): List<AgendaEvent> {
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
