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
        readWindow(first, last).groupBy(AgendaEvent::date).let { grouped ->
            val order = eventOrder()
            grouped.mapValues { (_, events) -> sorted(events, order) }
        }

    private fun readWindow(first: String, last: String): List<AgendaEvent> {
        val windowExams = exams.between(first, last)
        val names by lazy(LazyThreadSafetyMode.NONE) { courses.datedCourseNames(includeLegacyManual = true) }
        val tags = if (windowExams.isEmpty()) emptyMap() else ExamClassification.tagsForIds(
            exams.classificationRows(), windowExams.mapTo(mutableSetOf()) { it.id }) { names[it].orEmpty() }
        return courses.agendaCoursesBetween(first, last).mapNotNull(AgendaEvent::from) +
            windowExams.mapNotNull { AgendaEvent.from(it, tags[it.id]) } +
            tasks.between(first, last).mapNotNull(AgendaEvent::from)
    }

    fun refreshDates(eventsByDate: Map<String, List<AgendaEvent>>, dates: Set<String>): Map<String, List<AgendaEvent>> {
        if (dates.isEmpty()) return eventsByDate
        // 调用方已将变化限制在当前日程窗口，批量读取后只替换实际变化的日期。
        val grouped = readWindow(dates.min(), dates.max()).filter { it.date in dates }.groupBy(AgendaEvent::date)
        val order = eventOrder()
        return eventsByDate.toMutableMap().apply {
            for (date in dates) {
                val day = grouped[date]
                if (day.isNullOrEmpty()) remove(date) else put(date, sorted(day, order))
            }
        }
    }

    fun refreshManualDates(eventsByDate: Map<String, List<AgendaEvent>>, dates: Set<String>): Map<String, List<AgendaEvent>> {
        if (dates.isEmpty()) return eventsByDate
        val manual = tasks.onDates(dates).mapNotNull(AgendaEvent::from).groupBy { it.date }
        val order = eventOrder()
        return eventsByDate.toMutableMap().apply {
            for (date in dates) {
                val existing = get(date).orEmpty().filter { it.manualId == null }
                val events = sorted(existing + manual[date].orEmpty(), order)
                if (events.isEmpty()) remove(date) else put(date, events)
            }
        }
    }

    fun applyManualEdit(
        current: Map<String, List<AgendaEvent>>, dates: Set<String>, id: Long, replacement: AgendaEvent?
    ): Map<String, List<AgendaEvent>> {
        val order = eventOrder()
        return current.toMutableMap().apply {
            dates.forEach { date ->
                val entries = get(date).orEmpty().filterNot { it.manualId == id }
                val updated = sorted(entries + listOfNotNull(replacement?.takeIf { it.date == date }), order)
                if (updated.isEmpty()) remove(date) else put(date, updated)
            }
        }
    }

    private fun sorted(events: List<AgendaEvent>, order: Comparator<AgendaEvent> = eventOrder()): List<AgendaEvent> =
        AgendaConflictOrder.promote(events.sortedWith(order))

    private fun eventOrder(): Comparator<AgendaEvent> {
        val collator = Collator.getInstance(Locale.CHINA).apply { strength = Collator.PRIMARY }
        return compareBy<AgendaEvent> { it.start }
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
    }
}
