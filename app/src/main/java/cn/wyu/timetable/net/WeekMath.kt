package cn.wyu.timetable.net

import java.time.LocalDate

/** 基于周日期表计算教学周。 */
object WeekMath {
    /** 学期最大教学周数。 */
    const val MAX_WEEK = 20

    /** 未手动选择学期时，课表页与桌面组件使用同一个默认学期。 */
    fun defaultSemesterCode(today: LocalDate): String {
        val year = if (today.monthValue >= 8) today.year else today.year - 1
        return "$year${if (today.monthValue in 2..7) "02" else "01"}"
    }

    /** 从学期内已知的一天推算指定教学周的星期日期。 */
    fun dateFromAnchor(week: Int, day: Int, knownWeek: Int, knownDate: LocalDate): LocalDate? {
        if (week !in 1..MAX_WEEK || day !in 1..7 || knownWeek !in 1..MAX_WEEK) return null
        val monday = knownDate.minusDays((knownDate.dayOfWeek.value - 1).toLong())
        return monday.plusWeeks((week - knownWeek).toLong()).plusDays((day - 1).toLong())
    }

    /** 查找包含当天日期的教学周。 */
    fun currentWeekFor(today: LocalDate, datesByWeek: Map<Int, List<LocalDate>>): Int? =
        datesByWeek.entries.firstOrNull { (_, dates) ->
            dates.isNotEmpty() && today >= dates.min() && today <= dates.max()
        }?.key

    /** 冷启动时按教学日期定位学期和周次，不沿用上次浏览位置。 */
    internal fun defaultTimetablePosition(
        today: LocalDate,
        datesBySemester: Map<String, Map<Int, List<LocalDate>>>,
        fallbackSemester: String
    ): DefaultTimetablePosition {
        data class WeekRange(val week: Int, val start: LocalDate, val end: LocalDate)
        data class Candidate(
            val semester: String,
            val week: Int,
            val distance: Long,
            val future: Boolean
        )

        val rangesBySemester = datesBySemester.mapNotNull { (semester, weeks) ->
            val ranges = weeks.mapNotNull { (week, dates) ->
                if (week !in 1..MAX_WEEK || dates.isEmpty()) return@mapNotNull null
                val monday = dates.min().minusDays((dates.min().dayOfWeek.value - 1).toLong())
                WeekRange(week, monday, monday.plusDays(6))
            }.sortedBy { it.week }
            ranges.takeIf { it.isNotEmpty() }?.let { semester to it }
        }

        rangesBySemester.asSequence()
            .flatMap { (semester, ranges) -> ranges.asSequence()
                .filter { today >= it.start && today <= it.end }
                .map { DefaultTimetablePosition(semester, it.week) }
            }
            .sortedByDescending { it.semester }
            .firstOrNull()?.let { return it }

        val candidates = rangesBySemester.mapNotNull { (semester, ranges) ->
            val firstKnown = ranges.first()
            val first = firstKnown.copy(
                week = 1
            )
            val last = ranges.last()
            val selected = when {
                today < first.start -> first
                today > last.end -> last
                else -> ranges.minWithOrNull(
                    compareBy<WeekRange> { rangeDistance(today, it.start, it.end) }
                        .thenBy { today < it.start }
                        .thenBy { it.week }
                )
            } ?: return@mapNotNull null
            Candidate(
                semester = semester,
                week = selected.week,
                distance = rangeDistance(today, selected.start, selected.end),
                future = today < selected.start
            )
        }

        val nearest = candidates.minWithOrNull(
            compareBy<Candidate> { it.distance }
                .thenByDescending { it.future }
                .thenByDescending { it.semester }
        )
        return nearest?.let { DefaultTimetablePosition(it.semester, it.week) }
            ?: DefaultTimetablePosition(fallbackSemester, 1)
    }

    private fun rangeDistance(today: LocalDate, start: LocalDate, end: LocalDate): Long = when {
        today < start -> java.time.temporal.ChronoUnit.DAYS.between(today, start)
        today > end -> java.time.temporal.ChronoUnit.DAYS.between(end, today)
        else -> 0L
    }

/** 获取一周周一到周日的日期范围。 */
    fun rangeOf(dates: List<LocalDate>): Pair<LocalDate, LocalDate>? =
        dates.takeIf { it.isNotEmpty() }?.let { it.min() to it.max() }

    /** 同时兼容门户的周日开头和周一开头日期表。 */
    fun portalCalendar(dates: List<Pair<Int, String>>): PortalWeekCalendar? {
        val monday = portalMonday(dates) ?: return null
        return PortalWeekCalendar(monday, dates.first { it.first == 7 }.second == monday.minusDays(1).toString())
    }

/** 校验门户日期表并取得其中的周一；不改变周日实际归属。 */
    fun portalMonday(dates: List<Pair<Int, String>>): LocalDate? {
        if (dates.size != 7 || dates.map { it.first }.toSet() != (1..7).toSet()) return null
        val monday = parseDate(dates.first { it.first == 1 }.second) ?: return null
        if (monday.dayOfWeek.value != 1) return null
        val consistent = dates.all { (day, value) ->
            val date = parseDate(value)
            date == monday.plusDays((day - 1).toLong()) || (day == 7 && date == monday.minusDays(1))
        }
        return monday.takeIf { consistent }
    }

    fun parseDate(value: String): LocalDate? = runCatching { LocalDate.parse(value) }.getOrNull()
}

internal data class DefaultTimetablePosition(val semester: String, val week: Int)

/** 来源周次保留给同步身份，展示周次按应用周一到周日的顺序换算。 */
data class PortalWeekCalendar(val firstMonday: LocalDate, val sundayFirst: Boolean) {
    fun date(week: Int, day: Int): LocalDate {
        require(week in 1..30 && day in 1..7)
        val offset = if (sundayFirst && day == 7) -1 else day - 1
        return firstMonday.plusWeeks((week - 1).toLong()).plusDays(offset.toLong())
    }

    fun displayWeek(week: Int, day: Int): Int = week - if (sundayFirst && day == 7) 1 else 0
}
