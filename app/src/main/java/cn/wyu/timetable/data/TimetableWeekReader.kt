package cn.wyu.timetable.data

import cn.wyu.timetable.Course
import cn.wyu.timetable.net.DefaultTimetablePosition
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

    /** 计算冷启动默认位置，优先使用完整教学日期表。 */
    fun defaultPosition(today: LocalDate = LocalDate.now(CHINA_TIME)): DefaultTimetablePosition {
        val fallbackSemester = WeekMath.defaultSemesterCode(today)
        val teachingWeeks = repo.teachingWeeks()
        val courseWeeks = repo.datedCourseWeeks()
        val semesters = (teachingWeeks.keys + courseWeeks.keys + repo.semestersWithData().map { it.code }).toSet()
        val datesBySemester = semesters.mapNotNull { semester ->
            val dates = (teachingWeeks[semester].orEmpty().keys + courseWeeks[semester].orEmpty().keys)
                .associateWith { week ->
                    (teachingWeeks[semester].orEmpty()[week].orEmpty() +
                        courseWeeks[semester].orEmpty()[week].orEmpty()).distinct()
                }
            dates.takeIf { it.isNotEmpty() }?.let { semester to it }
        }.toMap()
        return WeekMath.defaultTimetablePosition(today, datesBySemester, fallbackSemester)
    }

    /** 首次进入没有已选周次时，使用同一份当天教学周结果定位并构造快照。 */
    fun load(semester: String, requestedWeek: Int?, knownCurrentWeek: Int? = null,
             today: LocalDate = LocalDate.now(CHINA_TIME)): TimetableWeekSnapshot {
        val current = knownCurrentWeek ?: currentWeek(semester, today)
        val week = requestedWeek ?: current ?: 1
        val label = repo.semesterLabel(semester)
        val projection = repo.weekCourseProjection(semester)
        fun cards(targetWeek: Int, knownDates: Map<Int, String>): List<Course> {
            if (targetWeek !in 0..WeekMath.MAX_WEEK) return emptyList()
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
            if (targetWeek !in 0..WeekMath.MAX_WEEK) return saved
            val monday = saved.entries.firstNotNullOfOrNull { (day, text) ->
                WeekMath.parseDate(text)?.minusDays((day - 1).toLong())
            } ?: WeekMath.parseDate(projection.dateFor(targetWeek, 1))
                ?: (if (targetWeek == 0) WeekMath.parseDate(projection.dateFor(1, 1))?.minusWeeks(1) else null)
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
