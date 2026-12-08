package cn.wyu.timetable.data

import cn.wyu.timetable.net.TimetableParser
import cn.wyu.timetable.net.WeekMath
import cn.wyu.timetable.sync.CourseKeys
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale

internal class CourseEditRejected(message: String) : IllegalStateException(message)

data class CourseEditValues(val name: String, val teacher: String, val location: String,
    val date: LocalDate, val start: Int, val end: Int, val assessment: String) {
    fun validationError(): String? = when {
        name.isBlank() -> "请输入课程名称"
        start !in 1..10 -> "开始节次应为 1～10"
        end !in 1..10 -> "结束节次应为 1～10"
        end < start -> "结束节次过早"
        else -> null
    }
}

/** 课程共同信息与单次上课安排分别更新，保留教务来源标识。 */
object CourseEditing {
    private fun sourceName(row: StoredCourse): String {
        if (row.origin == StoredCourse.ORIGIN_MANUAL) return row.name.trim()
        val rawName = runCatching { JSONObject(row.raw).optString("kcmc").trim() }.getOrDefault("")
        if (rawName.isNotEmpty()) return rawName
        if (row.identityKey.startsWith("v2:")) {
            val source = runCatching { JSONArray(row.identityKey.removePrefix("v2:")).getString(4) }.getOrDefault("")
            if (source.startsWith("name:")) return source.removePrefix("name:")
        }
        return runCatching { JSONArray(CourseKeys.legacyAlias(row)).getString(4) }.getOrDefault(row.name).trim()
    }

    fun sameCourse(first: StoredCourse, other: StoredCourse): Boolean {
        if (first.semester != other.semester || first.origin != other.origin) return false
        val a = CourseKeys.portalVariant(first.raw)
        val b = CourseKeys.portalVariant(other.raw)
        if (a.isNotBlank() || b.isNotBlank()) return a.isNotBlank() && a == b
        val taskA = CourseKeys.portalCourse(first.raw)
        val taskB = CourseKeys.portalCourse(other.raw)
        if (taskA.isNotBlank() || taskB.isNotBlank()) return taskA.isNotBlank() && taskA == taskB
        return sourceName(first) == sourceName(other)
    }

    fun teachingWeek(date: LocalDate, dates: Map<Int, List<LocalDate>>, rows: List<StoredCourse>,
        original: StoredCourse?, defaultWeek: Int): Int? {
        val anchor = dates.entries.firstNotNullOfOrNull { (week, days) ->
            days.firstOrNull()?.takeIf { week in 1..WeekMath.MAX_WEEK }?.let { week to it }
        } ?: (listOfNotNull(original) + rows).firstNotNullOfOrNull { row ->
            WeekMath.parseDate(row.date)?.takeIf { row.week in 1..WeekMath.MAX_WEEK }?.let { row.week to it }
        } ?: return defaultWeek.takeIf { it in 1..WeekMath.MAX_WEEK }
        fun monday(value: LocalDate) = value.minusDays((value.dayOfWeek.value - 1).toLong())
        return (anchor.first + ChronoUnit.WEEKS.between(monday(anchor.second), monday(date)).toInt())
            .takeIf { it in 1..WeekMath.MAX_WEEK }
    }

    fun update(row: StoredCourse, original: StoredCourse, values: CourseEditValues,
        week: Int, selected: Boolean): StoredCourse {
        var changed = row.copy(
            name = if (selected || values.name != original.name) values.name else row.name,
            teacher = if (selected || values.teacher != original.teacher) values.teacher else row.teacher,
            location = if (selected || values.location != original.location) values.location else row.location
        )
        if (selected) {
            val periodsChanged = values.start != row.periodStart || values.end != row.periodEnd
            fun clock(minutes: Int?) = minutes?.let { "%02d:%02d".format(Locale.ROOT, it / 60, it % 60) }.orEmpty()
            changed = changed.copy(week = week, date = values.date.toString(), dayOfWeek = values.date.dayOfWeek.value,
                periodStart = values.start, periodEnd = values.end,
                periods = if (periodsChanged) (values.start..values.end).toSet() else row.periods,
                startTime = if (values.start != row.periodStart || row.startTime.isBlank())
                    clock(TimetableParser.sectionStartMinutes.getOrNull(values.start - 1)) else row.startTime,
                endTime = if (values.end != row.periodEnd || row.endTime.isBlank())
                    clock(TimetableParser.sectionEndMinutes(values.end)) else if (row.origin == StoredCourse.ORIGIN_MANUAL)
                    TimetableParser.correctedManualEndTime(values.end, row.endTime) else row.endTime,
                assessmentMethod = values.assessment)
        }
        if (changed == row) return row
        return changed.copy(
            userState = if (row.origin == StoredCourse.ORIGIN_API) StoredCourse.STATE_EDITED else row.userState,
            identityKey = if (row.origin == StoredCourse.ORIGIN_API) row.identityKey else CourseKeys.identity(
                row.semester, changed.week, changed.date, changed.dayOfWeek, changed.periodStart, changed.name),
            contentHash = CourseKeys.contentHash(changed.periodEnd, changed.teacher, changed.location,
                changed.startTime, changed.endTime, changed.periodsCsv(), changed.courseType,
                changed.isRetake, changed.assessmentMethod)
        )
    }
}
