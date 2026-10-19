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
            dates.isNotEmpty() && (dates.any { it == today } ||
                (dates.minOrNull()!! <= today && dates.maxOrNull()!! >= today))
        }?.key

/** 获取一周周一到周日的日期范围。 */
    fun rangeOf(dates: List<LocalDate>): Pair<LocalDate, LocalDate>? =
        dates.takeIf { it.isNotEmpty() }?.let { it.minOrNull()!! to it.maxOrNull()!! }

    /** 同时兼容门户的周日开头和周一开头日期表。 */
    fun portalCalendar(dates: List<Pair<Int, String>>): PortalWeekCalendar? {
        val monday = portalMonday(dates) ?: return null
        return PortalWeekCalendar(monday, dates.first { it.first == 7 }.second == monday.minusDays(1).toString())
    }

/** 校验门户日期表并取得其中的周一；不改变周日实际归属。 */
    fun portalMonday(dates: List<Pair<Int, String>>): LocalDate? {
        if (dates.size != 7 || dates.map { it.first }.toSet() != (1..7).toSet()) return null
        val monday = dates.firstOrNull { it.first == 1 }?.second?.let(::parseDate) ?: return null
        if (monday.dayOfWeek.value != 1) return null
        val consistent = dates.all { (day, value) ->
            val date = parseDate(value)
            date == monday.plusDays((day - 1).toLong()) || (day == 7 && date == monday.minusDays(1))
        }
        return monday.takeIf { consistent }
    }

    fun parseDate(value: String): LocalDate? = runCatching { LocalDate.parse(value) }.getOrNull()
}

/** 来源周次保留给同步身份，展示周次按应用周一到周日的顺序换算。 */
data class PortalWeekCalendar(val firstMonday: LocalDate, val sundayFirst: Boolean) {
    fun date(week: Int, day: Int): LocalDate {
        require(week in 1..30 && day in 1..7)
        val offset = if (sundayFirst && day == 7) -1 else day - 1
        return firstMonday.plusWeeks((week - 1).toLong()).plusDays(offset.toLong())
    }

    fun displayWeek(week: Int, day: Int): Int = week - if (sundayFirst && day == 7) 1 else 0
}
