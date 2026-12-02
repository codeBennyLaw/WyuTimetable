package cn.wyu.timetable.data

import cn.wyu.timetable.Course
import cn.wyu.timetable.net.WeekMath
import java.time.LocalDate
import java.time.ZoneId

private val CHINA_TIME = ZoneId.of("Asia/Shanghai")

internal data class TimetableWeekSnapshot(
    val week: Int,
    val semesterLabel: String,
    val current: List<Course>,
    val previous: List<Course>,
    val next: List<Course>,
    val previousDates: Map<Int, String>,
    val currentDates: Map<Int, String>,
    val nextDates: Map<Int, String>,
    val currentWeek: Int?,
    val firstDate: LocalDate?,
    val agendaMarkers: Map<String, List<String>>
)

/** 组合当前周及相邻两周的课程、日期、冲突和日程标记。 */
internal class TimetableWeekReader(
    private val repo: TimetableRepository,
    private val exams: ExamRepository,
    private val agendaTasks: ManualAgendaRepository
) {
    fun currentWeek(semester: String, today: LocalDate = LocalDate.now(CHINA_TIME)): Int? {
        return WeekMath.currentWeekFor(today, repo.datesByWeek(semester))
            ?: repo.weekForDate(semester, today.toString())
    }

    fun initialWeek(semester: String, savedWeek: Int, today: LocalDate = LocalDate.now(CHINA_TIME)): Int =
        savedWeek.takeIf { it in 1..WeekMath.MAX_WEEK } ?: currentWeek(semester, today) ?: 1

    fun load(semester: String, week: Int, knownCurrentWeek: Int? = null): TimetableWeekSnapshot {
        val label = repo.semesterLabel(semester)
        val projection = repo.weekCourseProjection(semester)
        fun cards(targetWeek: Int, knownDates: Map<Int, String>): List<Course> {
            if (targetWeek !in 1..WeekMath.MAX_WEEK) return emptyList()
            val displayed = projection.week(targetWeek, keepScheduledIfUndated = false, dates = {
                knownDates.values.toSet()
            }) { day ->
                knownDates[day].orEmpty()
            }
            return displayed.map {
                it.course.toCourse().copy(conflictGroup = it.groupKey, conflictCount = it.candidateCount)
            }
        }
        val dateWindow = repo.weekDateWindow(semester, week)
        fun datesFor(targetWeek: Int, saved: Map<Int, String>): Map<Int, String> {
            if (targetWeek !in 1..WeekMath.MAX_WEEK) return saved
            val monday = saved.entries.firstNotNullOfOrNull { (day, text) ->
                WeekMath.parseDate(text)?.minusDays((day - 1).toLong())
            } ?: WeekMath.parseDate(projection.dateFor(targetWeek, 1))
                ?: return saved
            return (1..7).associateWith { saved[it] ?: monday.plusDays((it - 1).toLong()).toString() }
        }
        val previousDates = datesFor(week - 1, dateWindow.previous)
        val currentDates = datesFor(week, dateWindow.current)
        val nextDates = datesFor(week + 1, dateWindow.next)
        val shownDates = (previousDates.values + currentDates.values + nextDates.values)
            .filter { WeekMath.parseDate(it) != null }.toSet()
        val markers = if (shownDates.isEmpty()) emptyMap() else {
            val start = shownDates.min()
            val end = shownDates.max()
            AgendaHeaderMarkers.labels(
                exams.forSemesterBetween(semester, start, end).mapNotNull { AgendaEvent.from(it) } +
                    agendaTasks.between(start, end).mapNotNull { AgendaEvent.from(it) }
            ).filterKeys { it in shownDates }
        }
        val today = LocalDate.now(CHINA_TIME)
        val current = knownCurrentWeek ?: currentWeek(semester, today)
        return TimetableWeekSnapshot(
            week = week,
            semesterLabel = label?.ifBlank { semester } ?: semester,
            current = cards(week, currentDates),
            previous = cards(week - 1, previousDates),
            next = cards(week + 1, nextDates),
            previousDates = previousDates,
            currentDates = currentDates, nextDates = nextDates,
            currentWeek = current,
            firstDate = if (week == current) today else currentDates.values.mapNotNull(WeekMath::parseDate).minOrNull(),
            agendaMarkers = markers
        )
    }
}
